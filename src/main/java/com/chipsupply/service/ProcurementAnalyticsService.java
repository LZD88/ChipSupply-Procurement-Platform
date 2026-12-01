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
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;

/** Aggregate fact rows in MySQL, paginate only after global scoring/sorting. */
@Service
public class ProcurementAnalyticsService {
    private final NamedParameterJdbcTemplate jdbc;
    private final Clock clock;
    @org.springframework.beans.factory.annotation.Value("${chipsupply.analytics.legacy-max-items:1000}")
    private int legacyMaxItems=1000;
    private final Map<String,String> queries=new HashMap<>();
    @Autowired public ProcurementAnalyticsService(JdbcTemplate jdbc) { this(jdbc,Clock.systemDefaultZone()); }
    public ProcurementAnalyticsService(JdbcTemplate jdbc,Clock clock) {
        this.jdbc=new NamedParameterJdbcTemplate(jdbc);this.clock=clock;
        for(String kind:List.of("replenishment","supplier-risks","order-anomalies","reconciliation")) {
            try { queries.put(kind,new ClassPathResource("db/analytics-"+kind+".sql").getContentAsString(StandardCharsets.UTF_8)); }
            catch(IOException error) { throw new IllegalStateException("Missing analytics query: "+kind,error); }
        }
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Map<String,Object> page(String kind,int page,int size,String q,String level) {
        return query(kind,page,size,q,level,false);
    }

    private Map<String,Object> query(String kind,int page,int size,String q,String level,boolean legacy) {
        if(!queries.containsKey(kind)||page<1||page>100000||size<1||size>100||q!=null&&q.length()>100
                ||level!=null&&!level.isBlank()&&!(kind.equals("reconciliation")?Set.of("MATCHED","WAITING","DISCREPANCY"):Set.of("HIGH","MEDIUM","LOW")).contains(level)) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,"页码、筛选条件无效，每页必须为 1–100 条");
        }
        LocalDateTime now=LocalDateTime.now(clock);
        Map<String,Object> args=new HashMap<>();args.put("now",now);args.put("size",size);args.put("offset",(page-1L)*size);
        String name=switch(kind){case "replenishment"->"CONCAT_WS(' ',partName,partCode,model,supplierName)";case "supplier-risks"->"CONCAT_WS(' ',supplierName,supplierCode)";case "order-anomalies"->"CONCAT_WS(' ',orderNumber,partName)";default->"CONCAT_WS(' ',orderNumber,supplierName,invoiceNumber)";};
        String filtered="SELECT * FROM ("+queries.get(kind)+") facts WHERE 1=1";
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
        if(kind.equals("replenishment"))summary.put("model","近180天采购节奏 + 安全库存 + 供应商交期");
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
        items=items.stream().map(row->decorate(kind,row)).toList();
        Map<String,Object> result=new LinkedHashMap<>();
        result.put("items",items);result.put("summary",summary);result.put("total",total);result.put("page",page);result.put("size",size);
        result.put("generatedAt",now);result.put("calculationVersion","procurement-analytics-v2");
        if(kind.equals("replenishment"))result.put("sourceWindow",Map.of("start",now.minusDays(180),"end",now,"basis","completed-purchase-order-time-proxy"));
        return result;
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

    public String explainSql(String kind) { return "SELECT * FROM ("+queries.get(kind)+") facts LIMIT 20"; }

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
