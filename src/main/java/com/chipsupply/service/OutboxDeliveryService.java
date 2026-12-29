package com.chipsupply.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import com.chipsupply.common.exception.DocumentConflictException;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;

/** Lease ownership fences all terminal writes. Delivery is still at least once. */
@Service
public class OutboxDeliveryService {
    private static final String PENDING = """
            FROM outbox_event FORCE INDEX (ix_outbox_claim)
            WHERE status='PENDING' AND next_attempt_at<=NOW()
            ORDER BY id LIMIT 1
            """;
    private static final String EXPIRED = """
            FROM outbox_event FORCE INDEX (ix_outbox_expiry)
            WHERE status='PROCESSING' AND lease_until<=UTC_TIMESTAMP(6)
            ORDER BY id LIMIT 1
            """;
    // Compare only two IDs without locking the head of the other queue.
    private static final String FIRST_DUE = "(SELECT id,status " + PENDING + ") UNION ALL "
            + "(SELECT id,status " + EXPIRED + ") ORDER BY id LIMIT 1";
    private static final String EVENT = "SELECT id,event_id,event_type,aggregate_type,aggregate_id,"
            + "trace_id,payload_json,retry_count,delivery_revision ";
    private static final String LOCK_PENDING = EVENT + PENDING + " FOR UPDATE SKIP LOCKED";
    private static final String LOCK_EXPIRED = EVENT + """
            FROM outbox_event FORCE INDEX (ix_outbox_claim)
            WHERE status='PROCESSING' AND lease_until<=UTC_TIMESTAMP(6)
            ORDER BY id LIMIT 1 FOR UPDATE SKIP LOCKED
            """;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final RecoveryAudit audit;
    @Value("${chipsupply.events.max-attempts:8}") private int maxAttempts=8;
    @Value("${chipsupply.events.lease-seconds:60}") private int leaseSeconds=60;
    public OutboxDeliveryService(JdbcTemplate jdbc,PlatformTransactionManager manager,RecoveryAudit audit) {
        this.jdbc=jdbc;this.transaction=new TransactionTemplate(manager);this.audit=audit;
        this.transaction.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_READ_COMMITTED);
    }
    private Map<String,Object> lockNextDue() {
        var heads = jdbc.queryForList(FIRST_DUE);
        if (heads.isEmpty()) return null;
        boolean pending = "PENDING".equals(heads.get(0).get("status"));
        var rows = jdbc.queryForList(pending ? LOCK_PENDING : LOCK_EXPIRED);
        // The first queue may have been drained or locked between the two reads.
        if (rows.isEmpty()) rows = jdbc.queryForList(pending ? LOCK_EXPIRED : LOCK_PENDING);
        return rows.isEmpty() ? null : new LinkedHashMap<>(rows.get(0));
    }

    public Map<String,Object> claimNext() {
        return transaction.execute(status->{
            int maximum=Math.max(1,Math.min(100,maxAttempts));
            // Lock only eligible rows, never range-update the queue while another claimant scans it.
            for(int recovered=0;recovered<50;recovered++) {
                Map<String,Object> row=lockNextDue();
                if(row==null)return null;
                if(((Number)row.get("retry_count")).intValue()>=maximum) {
                    jdbc.update("UPDATE outbox_event SET status='DEAD',lease_token=NULL,lease_until=NULL,delivery_revision=delivery_revision+1,last_error='attempt_limit' WHERE id=?",row.get("id"));
                    continue;
                }
                String token=UUID.randomUUID().toString().replace("-","");
                jdbc.update("UPDATE outbox_event SET status='PROCESSING',lease_token=?,lease_until=DATE_ADD(UTC_TIMESTAMP(6),INTERVAL ? SECOND),retry_count=retry_count+1,delivery_revision=delivery_revision+1 WHERE id=?",token,Math.max(10,Math.min(600,leaseSeconds)),row.get("id"));
                row.put("lease_token",token);row.put("retry_count",((Number)row.get("retry_count")).intValue()+1);
                return row;
            }
            return null;
        });
    }
    public boolean published(long id,String token) {
        return jdbc.update("UPDATE outbox_event SET status='PUBLISHED',published_at=NOW(),last_error=NULL,lease_token=NULL,lease_until=NULL,delivery_revision=delivery_revision+1 WHERE id=? AND status='PROCESSING' AND lease_token=? AND lease_until>UTC_TIMESTAMP(6)",id,token)==1;
    }
    public boolean failed(long id,String token,String errorType,int attempt) {
        String safe=errorType!=null&&errorType.matches("[A-Za-z0-9_.]{1,100}")?errorType:"delivery_failed";
        return jdbc.update("UPDATE outbox_event SET status=IF(retry_count>=?,'DEAD','PENDING'),last_error=?,next_attempt_at=DATE_ADD(NOW(),INTERVAL ? SECOND),lease_token=NULL,lease_until=NULL,delivery_revision=delivery_revision+1 WHERE id=? AND status='PROCESSING' AND lease_token=? AND lease_until>UTC_TIMESTAMP(6)",
                Math.max(1,Math.min(100,maxAttempts)),safe,Math.min(300,1<<Math.min(Math.max(attempt-1,0),8)),id,token)==1;
    }
    public Map<String,Object> overview() {
        return overview(1,20,null);
    }
    public Map<String,Object> overview(int page,int size,String state) {
        if(page<1||page>100000||size<1||size>100||state!=null&&!Set.of("PENDING","PROCESSING","DEAD","PUBLISHED").contains(state))
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,"页码、每页数量或事件状态无效；每页必须为 1–100 条");
        String where=state==null?"status<>'PUBLISHED'":"status=?";
        List<Object> parameters=new ArrayList<>();if(state!=null)parameters.add(state);
        long total=jdbc.queryForObject("SELECT COUNT(*) FROM outbox_event WHERE "+where,Long.class,parameters.toArray());
        parameters.add(size);parameters.add((page-1L)*size);
        List<Map<String,Object>> rows=jdbc.queryForList("SELECT id,event_id AS eventId,event_type AS eventType,status,retry_count AS attempts,delivery_revision AS revision,lease_until AS leaseUntil,next_attempt_at AS nextAttemptAt,last_error AS errorType,created_at AS createdAt FROM outbox_event WHERE "+where+" ORDER BY id LIMIT ? OFFSET ?",parameters.toArray());
        for(Map<String,Object> row:rows)if(row.get("errorType") instanceof String value&&!value.matches("[A-Za-z0-9_.]{1,100}"))row.put("errorType","historical_delivery_error");
        return Map.of("items",rows,
                "counts",jdbc.queryForList("SELECT status,COUNT(*) AS total FROM outbox_event GROUP BY status"),"maxAttempts",Math.max(1,Math.min(100,maxAttempts)),
                "page",page,"size",size,"total",total,"hasMore",(page-1L)*size+rows.size()<total);
    }
    public void retry(long id,long revision,String actor) {
        transaction.executeWithoutResult(status->{
            int count=jdbc.update("UPDATE outbox_event SET status='PENDING',retry_count=0,next_attempt_at=NOW(),lease_token=NULL,lease_until=NULL,last_error=NULL,delivery_revision=delivery_revision+1 WHERE id=? AND status='DEAD' AND delivery_revision=?",id,revision);
            if(count!=1)throw new DocumentConflictException("OUTBOX_RETRY_CONFLICT","事件并非待人工处理，或已更新；请刷新后核对。");
            audit.append(actor,"OUTBOX_MANUAL_RETRY","outbox:"+id,revision+1,Map.of("eventIdentityPreserved",true));
        });
    }
}
