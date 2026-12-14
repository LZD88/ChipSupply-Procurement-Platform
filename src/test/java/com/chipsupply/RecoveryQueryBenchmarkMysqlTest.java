package com.chipsupply;

import com.chipsupply.service.ProcurementAnalyticsService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.DriverManager;
import java.time.LocalDateTime;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Opt-in, disposable-schema comparison; no business data or physical cold-cache claims. */
@EnabledIfEnvironmentVariable(named="CHIP_TEST_DB_URL",matches=".*chip_reliability_test_[0-9a-f]{12}.*")
@EnabledIfEnvironmentVariable(named="CHIP_ANALYTICS_BENCHMARK",matches="true")
class RecoveryQueryBenchmarkMysqlTest {
    @Test void fixedOrderSourceAggregationsStaySelectiveAsUnrelatedHistoryGrows() throws Exception {
        String url=System.getenv("CHIP_TEST_DB_URL");assertTrue(url.matches(".*/chip_reliability_test_[0-9a-f]{12}\\?.*"));
        try(var connection=DriverManager.getConnection(url,System.getenv("CHIP_TEST_DB_USER"),System.getenv("CHIP_TEST_DB_PASSWORD"))) {
            var jdbc=new JdbcTemplate(new SingleConnectionDataSource(connection,true));var named=new NamedParameterJdbcTemplate(jdbc);
            for(String table:List.of("goods_receipt_batch_line","goods_receipt_batch","procurement_issue","procurement_recovery_audit","event_consumption","outbox_event","business_event","supplier_invoice","goods_receipt","inventory","order_detail","logistics","purchase_order","part","supplier","user"))jdbc.update("DELETE FROM `"+table+"`");
            jdbc.update("INSERT INTO supplier(id,supplier_code,name) VALUES(1,'RECOVERY-S','Fixture supplier')");
            jdbc.update("INSERT INTO part(id,part_code,name,purchase_price,supplier_id) VALUES(1,'RECOVERY-P','Target part',2,1)");
            jdbc.update("INSERT INTO purchase_order(id,order_number,total_amount,status,order_time) VALUES(1,'RECOVERY-TARGET',20,1,'2026-11-01 00:00:00')");
            jdbc.update("INSERT INTO order_detail(order_id,part_id,quantity,unit_price) VALUES(1,1,10,2)");
            jdbc.update("INSERT INTO logistics(order_id,status) VALUES(1,2),(1,2)");
            var service=new ProcurementAnalyticsService(jdbc);
            String template=new ClassPathResource("db/analytics-order-anomalies.sql").getContentAsString(StandardCharsets.UTF_8);
            // Reproduce the old outer-only predicate using the same facts/scoring SQL.
            String before=template.replace("/* target-logistics */","").replace("/* target-detail */","").replace("/* target-order */","AND o.id=:issueId");
            String after=service.singleOrderAnomalySql();
            var arguments=Map.<String,Object>of("issueId",1L,"now",LocalDateTime.of(2026,12,1,0,0));
            String digits="(SELECT 0 n UNION ALL SELECT 1 UNION ALL SELECT 2 UNION ALL SELECT 3 UNION ALL SELECT 4 UNION ALL SELECT 5 UNION ALL SELECT 6 UNION ALL SELECT 7 UNION ALL SELECT 8 UNION ALL SELECT 9)";
            String sequence="SELECT a.n+b.n*10+c.n*100+d.n*1000+e.n*10000+2 AS id FROM "+digits+" a CROSS JOIN "+digits+" b CROSS JOIN "+digits+" c CROSS JOIN "+digits+" d CROSS JOIN "+digits+" e";
            List<Map<String,Object>> evidence=new ArrayList<>();
            for(int unrelated:List.of(10000,100000)) {
                int previous=unrelated==10000?1:10001;
                jdbc.update("INSERT INTO purchase_order(id,order_number,total_amount,status,order_time) SELECT id,CONCAT('RECOVERY-HISTORY-',id),20,4,'2026-10-01 00:00:00' FROM ("+sequence+") n WHERE id>? AND id<=?",previous,unrelated+1);
                jdbc.update("INSERT INTO order_detail(order_id,part_id,quantity,unit_price) SELECT id,1,10,2 FROM purchase_order WHERE id>?",previous);
                jdbc.update("INSERT INTO logistics(order_id,status) SELECT id,2 FROM purchase_order WHERE id>?",previous);
                jdbc.update("INSERT INTO logistics(order_id,status) SELECT id,2 FROM purchase_order WHERE id>?",previous);
                assertEquals(unrelated+1,jdbc.queryForObject("SELECT COUNT(*) FROM purchase_order",Integer.class));
                var json=new ObjectMapper().findAndRegisterModules();assertEquals(json.writeValueAsString(named.queryForList(before,arguments)),json.writeValueAsString(named.queryForList(after,arguments)));
                for(var phase:Map.of("before-outer-only",before,"after-source-predicates",after).entrySet()) {
                    List<Double> timings=new ArrayList<>();Map<String,Long> start=reads(jdbc);
                    for(int i=0;i<6;i++) {
                        long begin=System.nanoTime();var rows=named.queryForList(phase.getValue(),arguments);timings.add((System.nanoTime()-begin)/1_000_000D);
                        assertEquals(1,rows.size());assertEquals("Target part",rows.get(0).get("partName"));assertEquals("20.00",rows.get(0).get("totalAmount").toString());
                    }
                    Map<String,Long> end=reads(jdbc),delta=new LinkedHashMap<>();for(String key:start.keySet())delta.put(key,end.get(key)-start.get(key));
                    var explain=named.queryForList("EXPLAIN FORMAT=JSON "+phase.getValue(),arguments);
                    var analyze=named.queryForList("EXPLAIN ANALYZE "+phase.getValue(),arguments);
                    List<Double> warm=new ArrayList<>(timings.subList(1,timings.size()));Collections.sort(warm);
                    var record=new LinkedHashMap<String,Object>();record.put("unrelatedOrders",unrelated);record.put("targetOrderId",1);record.put("phase",phase.getKey());
                    record.put("firstMeasuredCallMs",timings.get(0));record.put("warmP50Ms",warm.get(2));record.put("warmP95Ms",warm.get(4));record.put("warmSamples",5);
                    record.put("sixCallsSessionHandlerReadDelta",delta);record.put("explain",explain);record.put("actualRowsAndLoops",analyze);evidence.add(record);
                    if(phase.getKey().startsWith("after")) {
                        long scans=delta.getOrDefault("Handler_read_rnd_next",0L)+delta.getOrDefault("Handler_read_next",0L);
                        assertTrue(scans<300,"A fixed one-detail/two-logistics target must not scan unrelated history: "+delta);
                    }
                }
            }
            var report=Map.of("environment","Windows native MySQL; random disposable schema","generatedAt",LocalDateTime.now().toString(),
                    "mysqlVersion",jdbc.queryForObject("SELECT VERSION()",String.class),"indexes","Existing schema indexes; no new indexes added",
                    "measurement","Same JDBC session; six calls per phase; shared MySQL buffers not flushed. Handler deltas measure source work, not returned rows.","results",evidence);
            Files.writeString(Path.of("docs/recovery-query-benchmark.json"),new ObjectMapper().writerWithDefaultPrettyPrinter().writeValueAsString(report));
        }
    }
    private Map<String,Long> reads(JdbcTemplate jdbc) {
        Map<String,Long> values=new LinkedHashMap<>();for(var row:jdbc.queryForList("SHOW SESSION STATUS LIKE 'Handler_read%'"))values.put(String.valueOf(row.get("Variable_name")),Long.parseLong(String.valueOf(row.get("Value"))));return values;
    }
}
