package com.chipsupply.service;

import com.chipsupply.common.exception.DocumentConflictException;
import com.chipsupply.security.AuthenticatedUser;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import java.time.LocalDate;
import java.util.*;

/** Annotations never write purchase orders, receipts, invoices or inventory. */
@Service @RequiredArgsConstructor
public class ProcurementIssueService {
    private final JdbcTemplate jdbc;
    private final ProcurementAnalyticsService analytics;
    private final RecoveryAudit audit;
    public record Update(@Min(0) long revision,@Pattern(regexp="[A-Za-z0-9_-]{2,50}") String assignee,
                         LocalDate deadline,@NotNull @Pattern(regexp="OPEN|IN_PROGRESS|READY_FOR_VERIFICATION") String state,
                         @NotNull @Size(max=1000) String note) {}
    public static String actor() {
        var authentication=SecurityContextHolder.getContext().getAuthentication();
        if(authentication==null||!(authentication.getPrincipal() instanceof AuthenticatedUser user))
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,"请先登录");
        return user.username();
    }
    private void validateKind(String kind) {
        if(!Set.of("order-anomalies","reconciliation").contains(kind))throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,"问题类别无效");
    }
    private void lockOrder(long orderId) {
        if(jdbc.queryForList("SELECT id FROM purchase_order WHERE id=? AND deleted=0 FOR UPDATE",orderId).isEmpty())
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,"采购订单不存在");
    }
    private Map<String,Object> metadata(String kind,long orderId) {
        var rows=jdbc.queryForList("SELECT kind,order_id AS orderId,assignee,deadline,state,note,revision,updated_by AS updatedBy,updated_at AS updatedAt,verified_at AS verifiedAt FROM procurement_issue WHERE kind=? AND order_id=?",kind,orderId);
        return rows.isEmpty()?new LinkedHashMap<>(Map.of("revision",0L,"state","OPEN","note","")):new LinkedHashMap<>(rows.get(0));
    }
    public Map<String,Object> detail(String kind,long orderId) {
        validateKind(kind);
        if(jdbc.queryForObject("SELECT COUNT(*) FROM purchase_order WHERE id=? AND deleted=0",Integer.class,orderId)==0)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,"采购订单不存在");
        Map<String,Object> result=metadata(kind,orderId);result.put("facts",analytics.issueFacts(kind,orderId));
        result.put("history",jdbc.queryForList("SELECT actor,action,revision,detail_json AS detail,created_at AS createdAt FROM procurement_recovery_audit WHERE resource_key=? ORDER BY id DESC LIMIT 30",kind+":"+orderId));
        result.put("kind",kind);result.put("orderId",orderId);return result;
    }
    public Map<String,Object> list(String kind,int page,int size) {
        validateKind(kind);
        if(page<1||page>100000||size<1||size>100)throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,"页码或每页数量无效");
        return Map.of("items",jdbc.queryForList("SELECT i.kind,i.order_id AS orderId,o.order_number AS orderNumber,i.assignee,i.deadline,i.state,i.note,i.revision,i.updated_by AS updatedBy,i.updated_at AS updatedAt,i.verified_at AS verifiedAt FROM procurement_issue i JOIN purchase_order o ON o.id=i.order_id AND o.deleted=0 WHERE i.kind=? ORDER BY i.updated_at DESC,i.order_id LIMIT ? OFFSET ?",kind,size,(page-1L)*size),
                "total",jdbc.queryForObject("SELECT COUNT(*) FROM procurement_issue i JOIN purchase_order o ON o.id=i.order_id AND o.deleted=0 WHERE i.kind=?",Long.class,kind),"page",page,"size",size);
    }
    private void safeNote(String note) {
        if(note==null||note.length()>1000||note.matches("(?is).*(bearer\\s+\\S+|(?:password|api[_-]?key|secret|token)\\s*[:=]\\s*\\S+).*")
                ||note.matches("(?s).*sk-[A-Za-z0-9_-]{12,}.*"))
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,"说明包含敏感内容或超出长度限制");
        for(var e:System.getenv().entrySet())if(e.getKey().matches("(?i).*(PASSWORD|SECRET|API_KEY|TOKEN).*")&&e.getValue().length()>=8&&note.contains(e.getValue()))
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,"说明包含敏感内容");
    }
    @Transactional(rollbackFor=Exception.class)
    public Map<String,Object> save(String kind,long orderId,Update body,String actor) {
        validateKind(kind);lockOrder(orderId);safeNote(body.note());
        if(body.revision()<0||!Set.of("OPEN","IN_PROGRESS","READY_FOR_VERIFICATION").contains(body.state()))
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,"处理状态或版本无效");
        if(body.assignee()!=null&&!body.assignee().isBlank()&&jdbc.queryForObject("SELECT COUNT(*) FROM `user` WHERE username=? AND status=1 AND deleted=0",Integer.class,body.assignee())==0)
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,"负责人必须是已有的启用账号");
        Map<String,Object> existing=metadata(kind,orderId);
        if(((Number)existing.get("revision")).longValue()!=body.revision())throw conflict();
        if(body.revision()==0) {
            var facts=analytics.issueFacts(kind,orderId);
            if(!active(kind,facts))throw new ResponseStatusException(HttpStatus.CONFLICT,"当前没有需要处理的问题，无需创建处理记录");
            jdbc.update("INSERT INTO procurement_issue(kind,order_id,assignee,deadline,state,note,revision,updated_by,updated_at) VALUES(?,?,?,?,?,?,1,?,UTC_TIMESTAMP(6))",kind,orderId,body.assignee(),body.deadline(),body.state(),body.note(),actor);
        } else if(jdbc.update("UPDATE procurement_issue SET assignee=?,deadline=?,state=?,note=?,revision=revision+1,updated_by=?,updated_at=UTC_TIMESTAMP(6),verified_at=NULL WHERE kind=? AND order_id=? AND revision=?",body.assignee(),body.deadline(),body.state(),body.note(),actor,kind,orderId,body.revision())!=1)throw conflict();
        Map<String,Object> data=new LinkedHashMap<>();data.put("state",body.state());data.put("assignee",body.assignee());data.put("deadline",body.deadline());data.put("note",body.note());
        audit.append(actor,"ISSUE_UPDATE",kind+":"+orderId,body.revision()+1,data);
        return detail(kind,orderId);
    }
    private boolean active(String kind,Map<String,Object> facts) {
        return kind.equals("order-anomalies")?!facts.isEmpty():!facts.isEmpty()&&!"MATCHED".equals(facts.get("matchStatus"));
    }
    @Transactional(rollbackFor=Exception.class)
    public Map<String,Object> verify(String kind,long orderId,long revision,String actor) {
        validateKind(kind);lockOrder(orderId);var existing=metadata(kind,orderId);
        if(revision<1||((Number)existing.get("revision")).longValue()!=revision)throw conflict();
        if(!"READY_FOR_VERIFICATION".equals(existing.get("state")))throw new ResponseStatusException(HttpStatus.CONFLICT,"请先提交为待验证");
        Map<String,Object> facts=analytics.issueFacts(kind,orderId);
        if(active(kind,facts)||kind.equals("reconciliation")&&facts.isEmpty())throw new ResponseStatusException(HttpStatus.CONFLICT,"业务核验仍有异常或缺少依据，不能认定修复");
        if(jdbc.update("UPDATE procurement_issue SET state='VERIFIED',revision=revision+1,updated_by=?,updated_at=UTC_TIMESTAMP(6),verified_at=UTC_TIMESTAMP(6) WHERE kind=? AND order_id=? AND revision=?",actor,kind,orderId,revision)!=1)throw conflict();
        audit.append(actor,"ISSUE_VERIFIED",kind+":"+orderId,revision+1,Map.of("facts",facts,"verification","current-business-data-read-only"));
        return detail(kind,orderId);
    }
    private DocumentConflictException conflict(){return new DocumentConflictException("ISSUE_REVISION_CONFLICT","处理记录已更新，请刷新后再保存。");}
}
