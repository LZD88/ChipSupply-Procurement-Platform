package com.chipsupply.service;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;

/** Aggregate fact rows in MySQL, paginate only after global scoring/sorting. */
@Service
public class ProcurementAnalyticsService {
    private static final String NET_REPLENISHMENT_VERSION = "replenishment-net-v1";
    private static final String NET_REPLENISHMENT_RESULT = "/* replenishment-result */";
    private final NamedParameterJdbcTemplate jdbc;
    private final Clock clock;
    private final String netReplenishmentSql;
    @org.springframework.beans.factory.annotation.Value("${chipsupply.analytics.legacy-max-items:1000}")
    private int legacyMaxItems=1000;
    private final Map<String,String> queries=new HashMap<>();
    @Autowired public ProcurementAnalyticsService(JdbcTemplate jdbc) { this(jdbc,Clock.systemDefaultZone()); }
    public ProcurementAnalyticsService(JdbcTemplate jdbc,Clock clock) {
        this.jdbc=new NamedParameterJdbcTemplate(jdbc);this.clock=clock;
        for(String kind:List.of("replenishment","supplier-risks","order-anomalies","reconciliation")) {
            queries.put(kind, loadQuery(kind));
        }
        netReplenishmentSql = loadQuery("replenishment-net");
        if (netReplenishmentSql.indexOf(NET_REPLENISHMENT_RESULT)<0)
            throw new IllegalStateException("Missing replenishment result marker");
    }

    private static String loadQuery(String kind) {
        try { return new ClassPathResource("db/analytics-"+kind+".sql").getContentAsString(StandardCharsets.UTF_8); }
        catch(IOException error) { throw new IllegalStateException("Missing analytics query: "+kind,error); }
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Map<String,Object> page(String kind,int page,int size,String q,String level) {
        return query(kind,page,size,q,level,false);
    }

    /** One snapshot for category totals and the selected page. No order or stock mutations. */
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Map<String,Object> todos(String kind, int page, int size) {
        return todos(kind, page, size, true);
    }

    @Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ)
    public Map<String,Object> todos(String kind, int page, int size, boolean includeAllCounts) {
        String orders = """
                SELECT id AS orderId, order_number AS orderNumber, order_time AS orderTime,
                       total_amount AS totalAmount, expected_delivery_date AS expectedDeliveryDate,
                       DATEDIFF(DATE(:now), expected_delivery_date) AS overdueDays
                FROM purchase_order WHERE deleted=0 AND
                """;
        String shortages = """
                SELECT stock.*, safetyStock-currentQuantity AS gap
                FROM (SELECT p.id AS partId, p.part_code AS partCode, p.name AS partName,
                             i.current_quantity AS currentQuantity,
                             GREATEST(COALESCE(i.safety_stock,0),COALESCE(p.stock_warning_value,0)) AS safetyStock
                      FROM inventory i JOIN part p ON p.id=i.part_id
                      WHERE i.deleted=0 AND p.deleted=0) stock
                WHERE currentQuantity<safetyStock
                """;
        record Queue(String sql, String sort) {}
        Map<String,Queue> queues = Map.of(
                "approval", new Queue(orders+"status=1", "orderTime,orderId"),
                "overdue", new Queue(orders+"status=3 AND expected_delivery_date<DATE(:now)", "expectedDeliveryDate,orderId"),
                "shortage", new Queue(shortages, "gap DESC,partId"),
                "discrepancy", new Queue("SELECT * FROM ("+queries.get("reconciliation")+
                        ") docs WHERE matchStatus='DISCREPANCY'", "orderTime,orderId"));
        if (!queues.containsKey(kind) || page<1 || page>100000 || size<1 || size>100) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,"待办类别或分页参数无效");
        }
        LocalDateTime now = LocalDateTime.now(clock);
        Map<String,Object> args = Map.of("now",now,"size",size,"offset",(page-1L)*size);
        Map<String,Long> counts = new LinkedHashMap<>();
        queues.forEach((name, queue) -> {
            if (includeAllCounts || name.equals(kind)) {
                counts.put(name, jdbc.queryForObject(
                        "SELECT COUNT(*) FROM (" + queue.sql() + ") tasks", args, Long.class));
            }
        });
        Queue selected = queues.get(kind);
        List<Map<String,Object>> items = jdbc.queryForList(selected.sql()+
                " ORDER BY "+selected.sort()+" LIMIT :size OFFSET :offset",args);
        if ("discrepancy".equals(kind)) {
            items = items.stream().map(ReconciliationService::evaluate).toList();
        }
        return Map.of("kind",kind,"counts",counts,"total",counts.get(kind),"page",page,
                "size",size,"items",items,"generatedAt",now);
    }

    private Map<String,Object> query(String kind,int page,int size,String q,String level,boolean legacy) {
        if(!queries.containsKey(kind)||page<1||page>100000||size<1||size>100||q!=null&&q.length()>100
                ||level!=null&&!level.isBlank()&&!(kind.equals("reconciliation")?Set.of("MATCHED","WAITING","DISCREPANCY"):Set.of("HIGH","MEDIUM","LOW")).contains(level)) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,"页码、筛选条件无效，每页必须为 1–100 条");
        }
        LocalDateTime now=LocalDateTime.now(clock);
        boolean netReplenishment = kind.equals("replenishment") && !legacy;
        Map<String,Object> args=new HashMap<>();args.put("now",now);args.put("size",size);args.put("offset",(page-1L)*size);
        String name=switch(kind){case "replenishment"->"CONCAT_WS(' ',partName,partCode,model,supplierName)";case "supplier-risks"->"CONCAT_WS(' ',supplierName,supplierCode)";case "order-anomalies"->"CONCAT_WS(' ',orderNumber,partName)";default->"CONCAT_WS(' ',orderNumber,supplierName,invoiceNumber)";};
        String filtered="SELECT * FROM ("+(netReplenishment?netReplenishmentSql:queries.get(kind))+") facts WHERE 1=1";
        if(q!=null&&!q.isBlank()){ filtered+=" AND "+name+" LIKE :q";args.put("q","%"+q.trim()+"%"); }
        if(level!=null&&!level.isBlank()){
            filtered+=" AND "+(kind.equals("reconciliation")?"matchStatus":kind.equals("order-anomalies")?"severity":"riskLevel")+"=:level";args.put("level",level);
        }
        String summarySql=switch(kind){
            case "replenishment"->"COUNT(*) AS total,COALESCE(SUM(riskLevel='HIGH'),0) AS highRiskCount,COALESCE(SUM(riskLevel='MEDIUM'),0) AS mediumRiskCount,COALESCE(SUM(recommendedQuantity>0),0) AS suggestedOrderCount,COALESCE(SUM(estimatedAmount),0) AS estimatedReplenishmentAmount";
            case "supplier-risks"->"COUNT(*) AS total,COUNT(*) AS supplierCount,COALESCE(SUM(riskLevel='HIGH'),0) AS highRiskCount,COALESCE(SUM(riskLevel='MEDIUM'),0) AS mediumRiskCount,COALESCE(ROUND(AVG(riskScore),1),0) AS averageRiskScore";
            case "order-anomalies"->"COUNT(*) AS total,COALESCE(SUM(severity='HIGH'),0) AS highCount,COALESCE(SUM(severity='MEDIUM'),0) AS mediumCount,COALESCE(SUM(severity='LOW'),0) AS lowCount";
            default->"COUNT(*) AS total,COALESCE(SUM(matchStatus='MATCHED'),0) AS matchedCount,COALESCE(SUM(matchStatus='DISCREPANCY'),0) AS discrepancyCount,COALESCE(SUM(matchStatus='WAITING'),0) AS waitingCount,COALESCE(ROUND(100*AVG(matchStatus='MATCHED'),1),0) AS matchRate,COALESCE(SUM(IF(matchStatus='DISCREPANCY',ABS(amountDifference),0)),0) AS exceptionAmount";
        };
        Map<String,Object> summary=new LinkedHashMap<>(jdbc.queryForMap("SELECT "+summarySql+" FROM ("+filtered+") population",args));
        long total=((Number)summary.remove("total")).longValue();
        if(legacy) {
            int limit=Math.max(1,Math.min(10000,legacyMaxItems));
            if(total>limit)throw new com.chipsupply.common.exception.LegacyAnalyticsLimitException(kind,limit,total);
            args.put("size",limit); // One result query; never aggregate each compatibility page again.
        }
        if(kind.equals("replenishment"))summary.put("model", netReplenishment
                ? "实际出库优先 · 按预计到货日抵扣在途 · 保留安全库存"
                : "近180天采购节奏 + 安全库存 + 供应商交期");
        if(kind.equals("supplier-risks"))summary.put("model","信用、履约、交期、合作状态、供应集中度五维评分");
        if(kind.equals("reconciliation"))summary.put("amountTolerance",new BigDecimal("1.00"));
        if(kind.equals("order-anomalies")) {
            String active="SELECT COUNT(*) FROM purchase_order WHERE deleted=0 AND status<4";
            if(q!=null&&!q.isBlank())active+=" AND (order_number LIKE :q OR id IN (SELECT od.order_id FROM order_detail od JOIN part p ON p.id=od.part_id AND p.deleted=0 WHERE od.deleted=0 AND p.name LIKE :q))";
            if(level!=null&&!level.isBlank())active="SELECT COUNT(*) FROM ("+filtered+") selected WHERE status<4";
            summary.put("activeOrderCount",jdbc.queryForObject(active,args,Long.class));summary.put("generatedAt",now);
        }
        String order=switch(kind){case "replenishment"->"riskScore DESC,coverageDays,partId";case "supplier-risks"->"riskScore DESC,supplierId";case "order-anomalies"->"FIELD(severity,'HIGH','MEDIUM','LOW'),COALESCE(CAST(expectedDeliveryDate AS CHAR),'null'),orderId";default->"orderTime DESC,orderId";};
        List<Map<String,Object>> items=jdbc.queryForList("SELECT * FROM ("+filtered+") population ORDER BY "+order+" LIMIT :size OFFSET :offset",args);
        items=items.stream().map(row->netReplenishment?decorateNetReplenishment(row):decorate(kind,row)).toList();
        Map<String,Object> result=new LinkedHashMap<>();
        result.put("items",items);result.put("summary",summary);result.put("total",total);result.put("page",page);result.put("size",size);
        result.put("generatedAt",now);result.put("calculationVersion",netReplenishment?NET_REPLENISHMENT_VERSION:"procurement-analytics-v2");
        if(kind.equals("replenishment"))result.put("sourceWindow",netReplenishment
                ? Map.of("start",now.toLocalDate().minusDays(180),"end",now.toLocalDate(),"basis","outbound-with-purchase-or-safety-stock-fallback")
                : Map.of("start",now.minusDays(180),"end",now,"basis","completed-purchase-order-time-proxy"));
        return result;
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Map<String,Object> replenishmentPart(Long partId) {
        if (partId == null || partId < 1) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,"物料编号无效");
        }
        LocalDateTime now = LocalDateTime.now(clock);
        Map<String,Object> args = Map.of("now",now,"partId",partId);
        String sql = netReplenishmentSql.replace("/* target-part */","AND p.id=:partId");
        List<Map<String,Object>> rows = jdbc.queryForList(sql,args);
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"物料没有可用的库存记录");
        Map<String,Object> raw = rows.get(0);
        Map<String,Object> result = decorateNetReplenishment(raw);
        result.put("generatedAt",now);
        result.put("timeline",replenishmentTimeline(partId,now,raw));
        return result;
    }

    private List<Map<String,Object>> replenishmentTimeline(Long partId,LocalDateTime now,Map<String,Object> row) {
        LocalDate date = now.toLocalDate();
        int horizon = n(row,"horizonDays").intValue();
        // Reuse the exact commitments used by the score, under the same database snapshot.
        String ranked = netReplenishmentSql.replace("/* target-part */","AND p.id=:partId");
        int resultStart = ranked.indexOf(NET_REPLENISHMENT_RESULT);
        String arrivalsSql = ranked.substring(0,resultStart) + """
                SELECT arrivalDay,quantity FROM commitments c JOIN materials f USING(partId)
                WHERE arrivalDay BETWEEN 0 AND f.horizonDays
                """;
        Map<Integer,BigDecimal> arrivals = new HashMap<>();
        for (Map<String,Object> arrival:jdbc.queryForList(arrivalsSql,Map.of("partId",partId,"now",now))) {
            arrivals.put(n(arrival,"arrivalDay").intValue(),decimal(arrival,"quantity"));
        }
        BigDecimal demand = decimal(row,"_demandPerDay");
        BigDecimal balance = decimal(row,"currentQuantity");
        List<Map<String,Object>> days = new ArrayList<>(horizon+1);
        for (int day=0;day<=horizon;day++) {
            BigDecimal inbound = arrivals.getOrDefault(day,BigDecimal.ZERO);
            BigDecimal consumed = day==0?BigDecimal.ZERO:demand;
            balance = balance.add(inbound).subtract(consumed);
            days.add(Map.of("date",date.plusDays(day),"projectedQuantity",balance.setScale(2,RoundingMode.FLOOR),
                    "inboundQuantity",inbound,"expectedConsumption",consumed.stripTrailingZeros()));
        }
        return days;
    }

    private static Map<String,Object> decorateNetReplenishment(Map<String,Object> original) {
        Map<String,Object> row = new LinkedHashMap<>(original);
        row.remove("_demandPerDay");
        for (String key:List.of("asOfDate","firstShortageDate","firstSafetyBreachDate")) {
            if (row.get(key) instanceof java.sql.Date date) row.put(key,date.toLocalDate());
        }
        row.put("calculationVersion",NET_REPLENISHMENT_VERSION);
        row.put("demandBasis", switch (String.valueOf(row.get("demandSource"))) {
            case "OUTBOUND" -> "按近 180 天内首次有效出库至今的实际出库量估计";
            case "PURCHASE_HISTORY" -> "出库记录不足，按近 180 天已完成采购量估计";
            default -> "历史记录不足，使用安全库存推算默认需求";
        });
        String reason = row.get("firstShortageDate") == null
                ? "预测期内库存未降至负数"
                : "预计 " + row.get("firstShortageDate") + " 首次出现库存缺口";
        if (n(row,"earlyGapQuantity").longValue()>0) reason += "。常规交期前最多低于安全库存 " + row.get("earlyGapQuantity") + " 片，需核对到货或加急";
        if (n(row,"uncertainInboundQuantity").longValue()>0) reason += "。另有 " + row.get("uncertainInboundQuantity") + " 片逾期或无预计日期，未计入预测";
        row.put("reason",reason);
        return row;
    }

    private static BigDecimal decimal(Map<String,Object> row,String key) {
        return new BigDecimal(n(row,key).toString());
    }

    /** Compatibility endpoint only; bounded clients use page(). */
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Map<String,Object> legacy(String kind) {
        Map<String,Object> result=query(kind,1,100,null,null,true);
        return Map.of("summary",result.get("summary"),"items",result.get("items"),
                "migration",Map.of("deprecated",true,"successor",successor(kind),"maxItems",Math.max(1,Math.min(10000,legacyMaxItems))));
    }

    public static String successor(String kind) { return kind.equals("reconciliation")?"/api/v2/control-tower/reconciliation":"/api/v2/intelligence/"+kind; }

    @Transactional(readOnly=true)
    public Map<String,Object> issueFacts(String kind,Long orderId) {
        if(kind.equals("reconciliation")) return reconcileOne(orderId);
        if(!kind.equals("order-anomalies")) throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,"问题类别无效");
        String single=singleOrderAnomalySql();
        List<Map<String,Object>> rows=jdbc.queryForList(single,Map.of("now",LocalDateTime.now(clock),"issueId",orderId));
        return rows.isEmpty()?Map.of():decorate(kind,rows.get(0));
    }

    @Transactional(readOnly=true)
    public Map<String,Object> reconcileOne(Long orderId) {
        String single=queries.get("reconciliation").replace("/* single-order-detail */","AND od.order_id=:id").replace("/* single-order */","AND o.id=:id");
        List<Map<String,Object>> rows=jdbc.queryForList(single,Map.of("id",orderId));
        return rows.isEmpty()?Map.of():ReconciliationService.evaluate(rows.get(0));
    }

    public String explainSql(String kind) { return "SELECT * FROM ("+(kind.equals("replenishment")?netReplenishmentSql:queries.get(kind))+") facts LIMIT 20"; }

    /** Explicit source predicates keep a single-order check independent of unrelated history. */
    public String singleOrderAnomalySql() {
        String sql=queries.get("order-anomalies");
        for(String marker:List.of("/* target-logistics */","/* target-detail */","/* target-order */"))
            if(sql.indexOf(marker)<0||sql.indexOf(marker)!=sql.lastIndexOf(marker))throw new IllegalStateException("Missing or repeated analytics target marker: "+marker);
        return sql.replace("/* target-logistics */","AND order_id=:issueId")
                .replace("/* target-detail */","AND d.order_id=:issueId")
                .replace("/* target-order */","AND o.id=:issueId");
    }

    private Map<String,Object> decorate(String kind,Map<String,Object> original) {
        Map<String,Object> row=new LinkedHashMap<>(original);
        if(kind.equals("replenishment")) {
            row.put("reason",SupplyIntelligenceService.replenishmentReason((String)row.get("riskLevel"),n(row,"currentQuantity").intValue(),n(row,"safetyStock").intValue(),n(row,"_coverage").doubleValue(),n(row,"leadTimeDays").intValue()));
        } else if(kind.equals("supplier-risks")) {
            row.put("dimensions",Map.of("credit",n(row,"_credit"),"delivery",n(row,"_delivery"),"leadTime",n(row,"_leadTime"),"cooperation",n(row,"_cooperation"),"concentration",n(row,"_concentration")));
            row.put("recommendation",SupplyIntelligenceService.supplierRecommendation((String)row.get("riskLevel"),n(row,"_onTimeFraction").doubleValue(),n(row,"status").intValue()));
        } else if(kind.equals("reconciliation")) {
            return ReconciliationService.evaluate(row);
        } else {
            List<SupplyIntelligenceService.OrderSignal> signals=new ArrayList<>();
            if(n(row,"approval").intValue()>0)signals.add(new SupplyIntelligenceService.OrderSignal("APPROVAL_STALLED","审批停滞","HIGH","待审核已超过 "+n(row,"ageDays").longValue()+" 天"));
            if(n(row,"shipment").intValue()>0)signals.add(new SupplyIntelligenceService.OrderSignal("SHIPMENT_MISSING","发运信息缺失","MEDIUM","订单已审核但尚未登记发运"));
            if(n(row,"overdue").intValue()>0)signals.add(new SupplyIntelligenceService.OrderSignal("DELIVERY_OVERDUE","交付逾期","HIGH","已超过预计交付日 "+n(row,"overdueDays").longValue()+" 天"));
            if(n(row,"logisticsException").intValue()>0)signals.add(new SupplyIntelligenceService.OrderSignal("LOGISTICS_EXCEPTION","物流异常","HIGH","物流节点已标记异常，请立即核查"));
            if(n(row,"late").intValue()>0)signals.add(new SupplyIntelligenceService.OrderSignal("DELIVERED_LATE","历史逾期交付","LOW","实际交付晚于承诺日期 "+n(row,"lateDays").longValue()+" 天"));
            var primary=signals.stream().filter(s->s.type().equals(row.get("type"))).findFirst().orElseThrow();
            row.put("title",primary.title());row.put("description",primary.description());row.put("signals",signals);
            row.put("suggestedAction",SupplyIntelligenceService.anomalyAction(primary.type()));
            for(String field:List.of("approval","shipment","overdue","logisticsException","late","overdueDays","lateDays","ageDays"))row.remove(field);
        }
        row.keySet().removeIf(key->key.startsWith("_"));return row;
    }
    private static Number n(Map<String,Object> row,String key) { return row.get(key) instanceof Number number?number:0; }
}
