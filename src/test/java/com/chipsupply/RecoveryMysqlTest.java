package com.chipsupply;

import com.chipsupply.common.exception.*;
import com.chipsupply.service.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import javax.sql.DataSource;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@SpringJUnitConfig(RecoveryMysqlTest.Config.class)
@EnabledIfEnvironmentVariable(named="CHIP_TEST_DB_URL",matches=".*chip_reliability_test_[0-9a-f]{12}.*")
class RecoveryMysqlTest {
    @Configuration @EnableTransactionManagement
    @Import({OutboxDeliveryService.class,RecoveryAudit.class,ProcurementAnalyticsService.class,ProcurementIssueService.class})
    static class Config {
        @Bean DataSource dataSource(){return new DriverManagerDataSource(System.getenv("CHIP_TEST_DB_URL"),System.getenv("CHIP_TEST_DB_USER"),System.getenv("CHIP_TEST_DB_PASSWORD"));}
        @Bean JdbcTemplate jdbc(DataSource ds){return new JdbcTemplate(ds);}
        @Bean PlatformTransactionManager transactionManager(DataSource ds){return new DataSourceTransactionManager(ds);}
        @Bean ObjectMapper objectMapper(){return new ObjectMapper().findAndRegisterModules();}
    }
    @Autowired JdbcTemplate jdbc;
    @Autowired OutboxDeliveryService delivery;
    @Autowired ProcurementIssueService issues;
    @Autowired ProcurementAnalyticsService analytics;
    @Autowired PlatformTransactionManager manager;
    @BeforeEach void fixture(){
        for(String table:List.of("goods_receipt_batch_line","goods_receipt_batch","procurement_issue","procurement_recovery_audit","event_consumption","outbox_event","business_event","supplier_invoice","goods_receipt","inventory","order_detail","logistics","purchase_order","part","supplier","user"))jdbc.update("DELETE FROM `"+table+"`");
        jdbc.update("INSERT INTO `user`(username,password,status) VALUES('reviewer','fixture',1),('disabled','fixture',2)");
        jdbc.update("INSERT INTO supplier(id,supplier_code,name) VALUES(1,'S-1','Fixture supplier')");
        jdbc.update("INSERT INTO part(id,part_code,name,purchase_price,supplier_id) VALUES(1,'P-1','Part one',2.00,1)");
        jdbc.update("INSERT INTO purchase_order(id,order_number,total_amount,status,order_time) VALUES(1,'PO-1',20.00,1,DATE_SUB(NOW(),INTERVAL 4 DAY))");
        jdbc.update("INSERT INTO order_detail(order_id,part_id,quantity,unit_price) VALUES(1,1,10,2.00)");
        ReflectionTestUtils.setField(delivery,"maxAttempts",2);
    }
    @AfterEach void cleanAnnotations(){jdbc.update("DELETE FROM procurement_issue");jdbc.update("DELETE FROM procurement_recovery_audit");}
    long event(String identity){jdbc.update("INSERT INTO outbox_event(event_id,aggregate_type,aggregate_id,event_type,trace_id,payload_json) VALUES(?,'ORDER','1','ORDER_CREATED','TRACE-1','{}')",identity);return jdbc.queryForObject("SELECT id FROM outbox_event WHERE event_id=?",Long.class,identity);}
    String token(Map<String,Object> claim){return (String)claim.get("lease_token");}
    @Test void claimsOldestDueEventAcrossBothQueuesSkippingDelayedAndLiveLeases() {
        long delayed = event("EVT-DELAYED");
        jdbc.update("UPDATE outbox_event SET next_attempt_at=NOW()+INTERVAL 1 HOUR WHERE id=?", delayed);
        event("EVT-LIVE");
        assertEquals("EVT-LIVE", delivery.claimNext().get("event_id"));
        event("EVT-PENDING");
        long expired = event("EVT-EXPIRED");
        jdbc.update("UPDATE outbox_event SET status='PROCESSING',lease_until=UTC_TIMESTAMP(6)-INTERVAL 1 SECOND WHERE id=?", expired);
        event("EVT-NEW");
        for (String expected : List.of("EVT-PENDING", "EVT-EXPIRED", "EVT-NEW")) {
            var claim = delivery.claimNext();
            assertEquals(expected, claim.get("event_id"));
            assertTrue(delivery.published(((Number)claim.get("id")).longValue(), token(claim)));
        }
        assertNull(delivery.claimNext());
    }
    @Test void concurrentClaimOwnsEachEventOnceAndDifferentInstancesCanClaim()throws Exception{
        long id=event("EVT-ONE");var pool=Executors.newFixedThreadPool(2);var barrier=new CyclicBarrier(2);
        try{
            Callable<Map<String,Object>> task=()->{barrier.await(5,TimeUnit.SECONDS);return delivery.claimNext();};
            Future<Map<String,Object>> a=pool.submit(task),b=pool.submit(task);var x=a.get(10,TimeUnit.SECONDS);var y=b.get(10,TimeUnit.SECONDS);
            assertTrue((x==null)^(y==null));assertEquals(id,((Number)(x==null?y:x).get("id")).longValue());
            assertEquals(1,jdbc.queryForObject("SELECT retry_count FROM outbox_event WHERE id=?",Integer.class,id));
            event("EVT-TWO");assertNotNull(delivery.claimNext());
        }finally{pool.shutdownNow();}
    }
    @Test void expiredLeaseIsRecoveredAndOldOwnerCannotFinish(){
        long id=event("EVT-CRASH");var a=delivery.claimNext();
        jdbc.update("UPDATE outbox_event SET lease_until=DATE_SUB(UTC_TIMESTAMP(6),INTERVAL 1 SECOND) WHERE id=?",id);
        assertFalse(delivery.published(id,token(a)));var b=delivery.claimNext();assertNotNull(b);assertNotEquals(token(a),token(b));
        assertFalse(delivery.failed(id,token(a),"OldWorker",1));assertTrue(delivery.published(id,token(b)));
        assertEquals("PUBLISHED",jdbc.queryForObject("SELECT status FROM outbox_event WHERE id=?",String.class,id));
    }
    @Test void boundedFailureAndManualRetryPreserveIdentityAndAudit(){
        long id=event("EVT-BOUNDED");var a=delivery.claimNext();assertTrue(delivery.failed(id,token(a),"BrokerUnavailable",1));
        jdbc.update("UPDATE outbox_event SET next_attempt_at=NOW() WHERE id=?",id);var b=delivery.claimNext();assertTrue(delivery.failed(id,token(b),"BrokerUnavailable",2));
        assertNull(delivery.claimNext());assertEquals("DEAD",jdbc.queryForObject("SELECT status FROM outbox_event WHERE id=?",String.class,id));
        long revision=jdbc.queryForObject("SELECT delivery_revision FROM outbox_event WHERE id=?",Long.class,id);
        assertThrows(DocumentConflictException.class,()->delivery.retry(id,revision-1,"reviewer"));delivery.retry(id,revision,"reviewer");
        assertEquals("EVT-BOUNDED",jdbc.queryForObject("SELECT event_id FROM outbox_event WHERE id=?",String.class,id));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM procurement_recovery_audit WHERE action='OUTBOX_MANUAL_RETRY'",Integer.class));
        assertThrows(DocumentConflictException.class,()->delivery.retry(id,revision,"reviewer"));assertNotNull(delivery.claimNext());
    }
    @Test void deadEventsRemainDiscoverableBeyondOneHundredAndStaleReplayIsRejected(){
        var backlog=new ArrayList<Object[]>();for(int i=0;i<125;i++)backlog.add(new Object[]{"EVT-BACKLOG-"+i});
        jdbc.batchUpdate("INSERT INTO outbox_event(event_id,aggregate_type,aggregate_id,event_type,trace_id,payload_json) VALUES(?,'ORDER','1','ORDER_CREATED','TRACE-BACKLOG','{}')",backlog);
        long id=event("EVT-LATE-DEAD");jdbc.update("UPDATE outbox_event SET status='DEAD',delivery_revision=9 WHERE id=?",id);
        long published=event("EVT-PUBLISHED");jdbc.update("UPDATE outbox_event SET status='PUBLISHED' WHERE id=?",published);
        jdbc.update("INSERT INTO event_consumption(consumer_name,event_id) VALUES('fixture','EVT-LATE-DEAD')");
        var first=delivery.overview(1,20,null);assertEquals(126L,first.get("total"));assertEquals(true,first.get("hasMore"));assertEquals(20,((List<?>)first.get("items")).size());
        var seventh=delivery.overview(7,20,null);assertEquals(false,seventh.get("hasMore"));assertEquals(6,((List<?>)seventh.get("items")).size());assertTrue(seventh.toString().contains("EVT-LATE-DEAD"));
        var filtered=delivery.overview(1,20,"DEAD");assertEquals(1L,filtered.get("total"));var row=(Map<?,?>)((List<?>)filtered.get("items")).get(0);assertEquals(id,((Number)row.get("id")).longValue());assertEquals(9L,((Number)row.get("revision")).longValue());
        assertThrows(DocumentConflictException.class,()->delivery.retry(id,8,"reviewer"));delivery.retry(id,9,"reviewer");
        assertThrows(DocumentConflictException.class,()->delivery.retry(id,9,"reviewer"));
        assertEquals("EVT-LATE-DEAD",jdbc.queryForObject("SELECT event_id FROM outbox_event WHERE id=?",String.class,id));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM event_consumption WHERE event_id='EVT-LATE-DEAD'",Integer.class));
        assertEquals(1L,delivery.overview(1,20,"PUBLISHED").get("total"));assertTrue(delivery.overview(1,20,"PUBLISHED").toString().contains("EVT-PUBLISHED"));
        for(int[] invalid:List.of(new int[]{0,20},new int[]{100001,20},new int[]{1,0},new int[]{1,101}))assertEquals(422,assertThrows(ResponseStatusException.class,()->delivery.overview(invalid[0],invalid[1],null)).getStatusCode().value());
        for(String invalid:List.of("dead","","INVALID"))assertEquals(422,assertThrows(ResponseStatusException.class,()->delivery.overview(1,20,invalid)).getStatusCode().value());
    }
    @Test void crashedFinalAttemptEndsDeadWithoutChangingEventIdentity(){
        long id=event("EVT-FINAL");jdbc.update("UPDATE outbox_event SET retry_count=1 WHERE id=?",id);delivery.claimNext();
        jdbc.update("UPDATE outbox_event SET lease_until=DATE_SUB(UTC_TIMESTAMP(6),INTERVAL 1 SECOND) WHERE id=?",id);
        assertNull(delivery.claimNext());assertEquals("DEAD",jdbc.queryForObject("SELECT status FROM outbox_event WHERE id=?",String.class,id));
        assertEquals("EVT-FINAL",jdbc.queryForObject("SELECT event_id FROM outbox_event WHERE id=?",String.class,id));
    }
    @Test void retryAuditFailureRollsBackState(){
        long id=event("EVT-ROLLBACK");jdbc.update("UPDATE outbox_event SET status='DEAD' WHERE id=?",id);
        RecoveryAudit broken=mock(RecoveryAudit.class);doThrow(new IllegalStateException("audit unavailable")).when(broken).append(anyString(),anyString(),anyString(),anyLong(),anyMap());
        var service=new OutboxDeliveryService(jdbc,manager,broken);assertThrows(IllegalStateException.class,()->service.retry(id,0,"reviewer"));
        assertEquals("DEAD",jdbc.queryForObject("SELECT status FROM outbox_event WHERE id=?",String.class,id));
    }
    @Test void oldExceptionMessagesAreNotExposedAndSmallLegacyCollectionsStayComplete(){
        long id=event("EVT-OLD");jdbc.update("UPDATE outbox_event SET last_error='Authorization: Bearer historical-private-data' WHERE id=?",id);
        String response=delivery.overview().toString();assertFalse(response.contains("historical-private-data"));assertTrue(response.contains("historical_delivery_error"));
        var batch=new ArrayList<Object[]>();for(int i=2;i<=105;i++)batch.add(new Object[]{i,"PO-"+i});
        jdbc.batchUpdate("INSERT INTO purchase_order(id,order_number,total_amount,status) VALUES(?,?,20,1)",batch);
        var legacy=analytics.legacy("reconciliation");assertEquals(105,((List<?>)legacy.get("items")).size());
        assertEquals(105L,((Number)((Map<?,?>)legacy.get("summary")).get("waitingCount")).longValue());
    }
    ProcurementIssueService.Update update(long revision,String owner,String state){return new ProcurementIssueService.Update(revision,owner,LocalDate.now().plusDays(3),state,"已联系业务负责人核对");}
    @Test void issueOwnershipRevisionAuditAndEvidenceStayIndependent(){
        Map<String,Object> original=jdbc.queryForMap("SELECT * FROM purchase_order WHERE id=1");
        assertThrows(ResponseStatusException.class,()->issues.save("order-anomalies",1,update(0,"missing","OPEN"),"reviewer"));
        assertThrows(ResponseStatusException.class,()->issues.save("order-anomalies",1,update(0,"disabled","OPEN"),"reviewer"));
        var saved=issues.save("order-anomalies",1,update(0,"reviewer","IN_PROGRESS"),"reviewer");assertEquals(1L,((Number)saved.get("revision")).longValue());
        assertThrows(DocumentConflictException.class,()->issues.save("order-anomalies",1,update(0,"reviewer","OPEN"),"reviewer"));
        assertThrows(ResponseStatusException.class,()->issues.save("order-anomalies",1,new ProcurementIssueService.Update(1,"reviewer",null,"OPEN","api_key=private-value"),"reviewer"));
        assertEquals(original,jdbc.queryForMap("SELECT * FROM purchase_order WHERE id=1"));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM procurement_recovery_audit WHERE action='ISSUE_UPDATE'",Integer.class));
    }
    @Test void simultaneousIssueEditorsCannotOverwriteEachOther()throws Exception{
        var pool=Executors.newFixedThreadPool(2);var barrier=new CyclicBarrier(2);
        Callable<Boolean> edit=()->{barrier.await(5,TimeUnit.SECONDS);try{issues.save("order-anomalies",1,update(0,"reviewer","IN_PROGRESS"),"reviewer");return true;}catch(DocumentConflictException expected){return false;}};
        try{
            Future<Boolean> a=pool.submit(edit),b=pool.submit(edit);assertNotEquals(a.get(10,TimeUnit.SECONDS),b.get(10,TimeUnit.SECONDS));
            assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM procurement_issue",Integer.class));
            assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM procurement_recovery_audit WHERE action='ISSUE_UPDATE'",Integer.class));
        }finally{pool.shutdownNow();}
    }
    @Test void verificationRejectsExistingProblemThenChecksCurrentFactsOnly(){
        issues.save("order-anomalies",1,update(0,"reviewer","READY_FOR_VERIFICATION"),"reviewer");
        assertThrows(ResponseStatusException.class,()->issues.verify("order-anomalies",1,1,"reviewer"));
        jdbc.update("UPDATE purchase_order SET status=3,expected_delivery_date=DATE_ADD(CURRENT_DATE,INTERVAL 4 DAY) WHERE id=1");
        Map<String,Object> original=jdbc.queryForMap("SELECT * FROM purchase_order WHERE id=1");
        var result=issues.verify("order-anomalies",1,1,"reviewer");assertEquals("VERIFIED",result.get("state"));
        assertEquals(original,jdbc.queryForMap("SELECT * FROM purchase_order WHERE id=1"));
        assertEquals(2L,((Number)result.get("revision")).longValue());
    }
    @Test void reconciliationNeedsActualMatchedDocuments(){
        issues.save("reconciliation",1,update(0,"reviewer","READY_FOR_VERIFICATION"),"reviewer");
        assertThrows(ResponseStatusException.class,()->issues.verify("reconciliation",1,1,"reviewer"));
        jdbc.update("UPDATE purchase_order SET status=5 WHERE id=1");assertTrue(analytics.issueFacts("reconciliation",1L).isEmpty());
        assertThrows(ResponseStatusException.class,()->issues.verify("reconciliation",1,1,"reviewer"));
        assertEquals("READY_FOR_VERIFICATION",jdbc.queryForObject("SELECT state FROM procurement_issue WHERE kind='reconciliation' AND order_id=1",String.class));
        jdbc.update("UPDATE purchase_order SET status=1 WHERE id=1");
        jdbc.update("INSERT INTO goods_receipt(receipt_number,order_id,received_quantity,received_amount,received_at) VALUES('GR-1',1,10,20,NOW())");
        jdbc.update("INSERT INTO supplier_invoice(invoice_number,order_id,invoice_quantity,invoice_amount,invoice_date) VALUES('INV-1',1,10,20,CURRENT_DATE)");
        assertEquals("VERIFIED",issues.verify("reconciliation",1,1,"reviewer").get("state"));
    }
    @Test void singleOrderAnomaliesNeverBorrowAnotherOrdersPartOrLatestLogistics(){
        jdbc.update("INSERT INTO part(id,part_code,name,purchase_price,supplier_id) VALUES(2,'P-2','Other part',9.99,1)");
        jdbc.update("INSERT INTO purchase_order(id,order_number,total_amount,status,order_time,expected_delivery_date) VALUES(2,'PO-OTHER',39.96,3,NOW(),DATE_ADD(CURRENT_DATE,INTERVAL 4 DAY))");
        jdbc.update("INSERT INTO order_detail(order_id,part_id,quantity,unit_price) VALUES(2,2,4,9.99)");
        jdbc.update("INSERT INTO logistics(order_id,status) VALUES(1,4),(1,2),(2,4)");
        var first=analytics.issueFacts("order-anomalies",1L);assertEquals("Part one",first.get("partName"));assertEquals("20.00",first.get("totalAmount").toString());assertEquals("APPROVAL_STALLED",first.get("type"));assertEquals(1L,((Number)first.get("signalCount")).longValue());
        var other=analytics.issueFacts("order-anomalies",2L);assertEquals("Other part",other.get("partName"));assertEquals("39.96",other.get("totalAmount").toString());assertEquals("LOGISTICS_EXCEPTION",other.get("type"));
        var batch=(List<Map<String,Object>>)analytics.page("order-anomalies",1,20,null,null).get("items");
        var batchFirst=batch.stream().filter(row->((Number)row.get("orderId")).longValue()==1).findFirst().orElseThrow();
        assertEquals(first.keySet(),batchFirst.keySet());first.forEach((key,value)->{if(value instanceof Number number)assertEquals(0,new java.math.BigDecimal(number.toString()).compareTo(new java.math.BigDecimal(batchFirst.get(key).toString())),key);else assertEquals(value,batchFirst.get(key),key);});
        assertTrue(analytics.issueFacts("order-anomalies",999L).isEmpty());
        assertThrows(ResponseStatusException.class,()->issues.verify("reconciliation",999,1,"reviewer"));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM procurement_issue WHERE order_id=999",Integer.class));
    }
    @Test void legacyOverLimitFailsBeforeAnyTruncatedResponseAndSmallPopulationRemainsComplete(){
        ReflectionTestUtils.setField(analytics,"legacyMaxItems",1);
        assertEquals(1,((List<?>)analytics.legacy("reconciliation").get("items")).size());
        jdbc.update("INSERT INTO purchase_order(id,order_number,total_amount,status) VALUES(2,'PO-2',20,1)");
        var error=assertThrows(LegacyAnalyticsLimitException.class,()->analytics.legacy("reconciliation"));
        assertEquals("/api/v2/control-tower/reconciliation",error.getSuccessor());assertEquals(2,error.getTotal());
        var one=analytics.page("reconciliation",1,1,null,null);var two=analytics.page("reconciliation",2,1,null,null);
        assertEquals(one.get("summary"),two.get("summary"));assertEquals(2L,one.get("total"));
        ReflectionTestUtils.setField(analytics,"legacyMaxItems",1000);
    }
}
