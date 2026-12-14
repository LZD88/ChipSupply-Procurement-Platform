package com.chipsupply;

import com.chipsupply.service.ProcurementAnalyticsService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.AbstractDataSource;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import javax.sql.DataSource;
import java.lang.management.ManagementFactory;
import java.lang.reflect.*;
import java.sql.*;
import java.time.LocalDateTime;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="CHIP_ANALYTICS_BENCHMARK",matches="true")
class AnalyticsBenchmarkMysqlTest {
    private static final Map<String,String[]> ANALYTICS_INDEXES=Map.of(
        "ix_analytics_order_window",new String[]{"purchase_order","deleted,status,order_time,id"},
        "ix_analytics_outbound_history",new String[]{"business_event","event_type,aggregate_type,aggregate_id,status,occurred_at"});
    private static void ensureAnalyticsIndexes(JdbcTemplate jdbc){
        ANALYTICS_INDEXES.forEach((name,spec)->{
            Integer exists=jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name=? AND index_name=?",Integer.class,spec[0],name);
            if(exists!=null&&exists==0)jdbc.execute("CREATE INDEX "+name+" ON "+spec[0]+"("+spec[1]+")");
        });
    }
    static class MeasuredSource extends AbstractDataSource {
        final DataSource delegate; long rows,queries;
        MeasuredSource(DataSource source){delegate=source;}
        @Override public Connection getConnection() throws SQLException {return wrap(delegate.getConnection(),Connection.class);}
        @Override public Connection getConnection(String a,String b)throws SQLException{return wrap(delegate.getConnection(a,b),Connection.class);}
        <T>T wrap(T value,Class<T> type){
            return (T)Proxy.newProxyInstance(type.getClassLoader(),new Class[]{type},(proxy,method,args)->{
                try {
                    Object result=method.invoke(value,args);
                    if(result instanceof PreparedStatement statement)return wrap(statement,PreparedStatement.class);
                    if(method.getName().equals("executeQuery")&&result instanceof ResultSet rs){queries++;return wrap(rs,ResultSet.class);}
                    if(type==ResultSet.class&&method.getName().equals("next")&&Boolean.TRUE.equals(result))rows++;
                    return result;
                }catch(InvocationTargetException error){throw error.getCause();}
            });
        }
    }
    @Test void benchmarkBoundedRowsAndExecutionPlans() throws Exception {
        String url=System.getenv("CHIP_TEST_DB_URL");assertNotNull(url);assertTrue(url.matches(".*/chip_reliability_test_[0-9a-f]{12}\\?.*"));
        MeasuredSource measured=new MeasuredSource(new DriverManagerDataSource(url,System.getenv("CHIP_TEST_DB_USER"),System.getenv("CHIP_TEST_DB_PASSWORD")));
        JdbcTemplate jdbc=new JdbcTemplate(measured);
        jdbc.update("INSERT INTO supplier(id,supplier_code,name) VALUES(1,'BENCH-S','Benchmark supplier')");
        jdbc.update("INSERT INTO part(id,part_code,name,purchase_price,supplier_id) VALUES(1,'BENCH-P1','Benchmark part 1',2,1),(2,'BENCH-P2','Benchmark part 2',2,1)");
        jdbc.update("INSERT INTO inventory(part_id,current_quantity,safety_stock) VALUES(1,10,100),(2,20,100)");
        ProcurementAnalyticsService analytics=new ProcurementAnalyticsService(jdbc);
        List<Map<String,Object>> evidence=new ArrayList<>();
        String digits="(SELECT 0 n UNION ALL SELECT 1 UNION ALL SELECT 2 UNION ALL SELECT 3 UNION ALL SELECT 4 UNION ALL SELECT 5 UNION ALL SELECT 6 UNION ALL SELECT 7 UNION ALL SELECT 8 UNION ALL SELECT 9)";
        String sequence="SELECT a.n+b.n*10+c.n*100+d.n*1000+e.n*10000+1 AS id FROM "+digits+" a CROSS JOIN "+digits+" b CROSS JOIN "+digits+" c CROSS JOIN "+digits+" d CROSS JOIN "+digits+" e";
        for(int count:List.of(10000,100000)){
            jdbc.update("INSERT INTO purchase_order(id,order_number,total_amount,status,order_time,expected_delivery_date,actual_delivery_date) SELECT id,CONCAT('BENCH-',id),40,IF(MOD(id,5)=0,1,4),DATE_SUB(NOW(),INTERVAL 30 DAY),DATE_SUB(CURDATE(),INTERVAL 5 DAY),CURDATE() FROM ("+sequence+") n WHERE id<=? AND id>?",count,count==10000?0:10000);
            jdbc.update("INSERT INTO order_detail(order_id,part_id,quantity,unit_price) SELECT id,1,10,2 FROM purchase_order WHERE id>?",count==10000?0:10000);
            jdbc.update("INSERT INTO order_detail(order_id,part_id,quantity,unit_price) SELECT id,2,10,2 FROM purchase_order WHERE id>?",count==10000?0:10000);
            for(String name:ANALYTICS_INDEXES.keySet()){
                if(count==100000)jdbc.execute("DROP INDEX "+name+" ON "+ANALYTICS_INDEXES.get(name)[0]);
            }
            for(String indexPhase:List.of("existing-indexes","analytics-indexes")) {
            if(indexPhase.equals("analytics-indexes")) {
                ensureAnalyticsIndexes(jdbc);
                ensureAnalyticsIndexes(jdbc);
            }
            for(String kind:List.of("replenishment","supplier-risks","order-anomalies","reconciliation")){
                measured.rows=measured.queries=0;
                Map<String,Long> sessionBefore=sessionReads(jdbc);
                for(var pool:ManagementFactory.getMemoryPoolMXBeans())if(pool.isValid())pool.resetPeakUsage();
                List<Double> timings=new ArrayList<>();long maxRows=0,maxQueries=0;
                for(int i=0;i<6;i++){
                    measured.rows=measured.queries=0;long begin=System.nanoTime();
                    Map<String,Object> result=analytics.page(kind,1,20,null,null);
                    timings.add((System.nanoTime()-begin)/1_000_000D);
                    assertTrue(((List<?>)result.get("items")).size()<=20);
                    maxRows=Math.max(maxRows,measured.rows);maxQueries=Math.max(maxQueries,measured.queries);
                    assertTrue(measured.rows<=(kind.equals("order-anomalies")?22:21),"Bounded materialization kind="+kind+" rows="+measured.rows+" queries="+measured.queries);
                }
                long peakHeap=ManagementFactory.getMemoryPoolMXBeans().stream().filter(p->p.getType()==java.lang.management.MemoryType.HEAP).mapToLong(p->p.getPeakUsage().getUsed()).sum();
                var named=new NamedParameterJdbcTemplate(jdbc);
                List<Map<String,Object>> plan=named.queryForList("EXPLAIN FORMAT=JSON "+analytics.explainSql(kind),Map.of("now",LocalDateTime.now()));
                List<Map<String,Object>> actualPlan=named.queryForList("EXPLAIN ANALYZE "+analytics.explainSql(kind),Map.of("now",LocalDateTime.now()));
                Map<String,Object> record=new LinkedHashMap<>();record.put("orders",count);record.put("kind",kind);record.put("firstApplicationCallMs",timings.get(0));
                record.put("indexPhase",indexPhase);
                List<Double> cold=new ArrayList<>();
                for(int sample=0;sample<5;sample++) {
                    Process child=new ProcessBuilder(java.nio.file.Path.of(System.getProperty("java.home"),"bin","java").toString(),
                        "-cp",System.getProperty("surefire.test.class.path",System.getProperty("java.class.path")),
                        AnalyticsBenchmarkMysqlTest.class.getName(),kind).redirectErrorStream(true).start();
                    String output=new String(child.getInputStream().readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);
                    assertEquals(0,child.waitFor(),"Cold JVM benchmark failed");
                    String value=output.lines().filter(line->line.startsWith("COLD_MS=")).findFirst().orElseThrow();
                    cold.add(Double.parseDouble(value.substring(8)));
                }
                Collections.sort(cold);record.put("coldP50Ms",cold.get(2));record.put("coldP95Ms",cold.get(4));record.put("coldSamples",cold.size());
                record.put("coldDefinition","first query in a fresh JVM; shared MySQL buffers remain warm/unspecified");
                List<Double> warm=new ArrayList<>(timings.subList(1,timings.size()));Collections.sort(warm);
                record.put("warmP50Ms",warm.get(2));record.put("warmP95Ms",warm.get(4));record.put("warmSamples",warm.size());
                record.put("maxMaterializedRows",maxRows);record.put("queriesPerPage",maxQueries);record.put("peakHeapBytes",peakHeap);
                record.put("explain",plan);record.put("actualRowsAndLoops",actualPlan);record.put("bufferState","first application invocation; shared MySQL buffer was not flushed");
                evidence.add(record);
            }
            }
        }
        Map<String,Object> report=Map.of("environment","native Windows, isolated MySQL schema","generatedAt",LocalDateTime.now().toString(),
            "jvm",System.getProperty("java.version"),"masterData",Map.of("suppliers",1,"parts",2,"inventory",2),"results",evidence);
        java.nio.file.Files.writeString(java.nio.file.Path.of("docs/analytics-benchmark.json"),new ObjectMapper().writerWithDefaultPrettyPrinter().writeValueAsString(report));
    }
    Map<String,Long> sessionReads(JdbcTemplate jdbc){
        Map<String,Long> result=new LinkedHashMap<>();
        for(var row:jdbc.queryForList("SHOW SESSION STATUS LIKE 'Handler_read%'") )result.put(String.valueOf(row.get("Variable_name")),Long.parseLong(String.valueOf(row.get("Value"))));
        return result;
    }
    public static void main(String[] args) {
        String url=System.getenv("CHIP_TEST_DB_URL");
        if(url==null||!url.matches(".*/chip_reliability_test_[0-9a-f]{12}\\?.*"))throw new IllegalArgumentException("isolated schema required");
        var source=new DriverManagerDataSource(url,System.getenv("CHIP_TEST_DB_USER"),System.getenv("CHIP_TEST_DB_PASSWORD"));
        var service=new ProcurementAnalyticsService(new JdbcTemplate(source));
        long started=System.nanoTime();service.page(args[0],1,20,null,null);
        System.out.println("COLD_MS="+(System.nanoTime()-started)/1_000_000D);
    }
}
