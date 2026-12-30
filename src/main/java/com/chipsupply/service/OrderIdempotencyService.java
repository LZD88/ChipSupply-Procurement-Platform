package com.chipsupply.service;

import com.chipsupply.common.enums.ResultCode;
import com.chipsupply.common.exception.BusinessException;
import com.chipsupply.common.exception.DocumentConflictException;
import com.chipsupply.entity.PurchaseOrderWithDetails;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.BeanPropertyRowMapper;
import com.chipsupply.entity.OrderDetailWithPart;
import java.util.Objects;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class OrderIdempotencyService {
    private final JdbcTemplate jdbc;
    private final PurchaseOrderService purchaseOrderService;
    private final ObjectMapper objectMapper;
    private final MeterRegistry metrics;

    public record Outcome(PurchaseOrderWithDetails order, boolean replayed) { }
    public record Lookup(String status, PurchaseOrderWithDetails order) { }

    @Transactional(rollbackFor = Exception.class)
    public Outcome create(String key, PurchaseOrderWithDetails order) {
        if (key == null || key.isBlank()) {
            createNew(order);
            return new Outcome(order, false);
        }
        return writeOnce(key, order, false);
    }

    /** Only an approved replacement of the details uses the amendment path. */
    @Transactional(rollbackFor = Exception.class)
    public Outcome amend(String key, PurchaseOrderWithDetails order) {
        var quote = order.getQuote();
        if (!order.isQuoteRequired() || quote == null || quote.decisionId() == null
                || quote.originalDecisionId() == null || quote.originalDecisionId().equals(quote.decisionId())
                || !("agent-update:" + quote.decisionId()).equals(key)) {
            throw new DocumentConflictException("QUOTE_REQUIRED", "修改明细需要原单和新报价，请重新比价并审批。");
        }
        return writeOnce(key, order, true);
    }

    private Outcome writeOnce(String key, PurchaseOrderWithDetails order, boolean amendment) {
        String resourceType = amendment ? "PURCHASE_ORDER_UPDATE" : "PURCHASE_ORDER";
        String normalized = key.trim();
        if (normalized.length() > 128 || !normalized.matches("[A-Za-z0-9._:-]{8,128}")) {
            throw new BusinessException("Idempotency-Key 格式无效（需为 8-128 位安全字符）");
        }
        String hash = hash(order);
        // The unique key serializes retries. This provisional row and the order commit together.
        try {
            jdbc.update("""
                INSERT INTO api_idempotency(idempotency_key,request_hash,resource_type,status,expires_at)
                VALUES (?,?,?,'RESERVED',NOW()+INTERVAL 1 DAY)
                ON DUPLICATE KEY UPDATE id=id
                """, normalized, hash, resourceType);
        } catch (org.springframework.dao.PessimisticLockingFailureException locked) {
            throw new BusinessException("相同订单请求正在处理中，请稍后重试", locked);
        }
        Map<String,Object> record = jdbc.queryForMap("""
                SELECT request_hash,resource_id,response_json,status,resource_type,
                       IF(updated_at <= NOW()-INTERVAL 2 MINUTE OR expires_at<=NOW(),1,0) AS stale
                FROM api_idempotency WHERE idempotency_key=? FOR UPDATE
                """, normalized);
        if (!hash.equals(record.get("request_hash")) || !resourceType.equals(record.get("resource_type"))) {
            metrics.counter("chipsupply.idempotency.conflicts").increment();
            throw new BusinessException("同一 Idempotency-Key 不可用于不同的订单内容");
        }
        String status = String.valueOf(record.get("status"));
        if ("COMPLETED".equals(status)) return replay(record);
        if (!"RESERVED".equals(status)) {
            if (amendment || !"PROCESSING".equals(status) || ((Number) record.get("stale")).intValue() != 1
                    || record.get("response_json") != null) {
                throw new BusinessException("相同订单请求正在处理中，请稍后重试");
            }
            PurchaseOrderWithDetails existing = reconcile(order, record.get("resource_id"));
            if (existing != null) {
                complete(normalized, existing);
                metrics.counter("chipsupply.idempotency.recovered").increment();
                return new Outcome(existing, true);
            }
        }
        if (amendment) {
            amendPending(order);
        } else {
            createNew(order);
        }
        complete(normalized, order);
        metrics.counter(amendment ? "chipsupply.idempotency.updated" : "chipsupply.idempotency.created").increment();
        return new Outcome(order, false);
    }

    private void createNew(PurchaseOrderWithDetails order) {
        var quote = order.isQuoteRequired() ? order.getQuote() : null;
        if (order.isQuoteRequired()) {
            verifyQuote(order);
            if (quote.originalDecisionId() != null) {
                throw new DocumentConflictException("QUOTE_CHANGED", "改单报价不能用于创建订单。");
            }
            // The original request hash binds the quote. It is not part of the resulting order.
            order.setQuote(null);
        }
        if (!purchaseOrderService.createOrder(order)) throw new BusinessException(ResultCode.DATA_EXISTS);
        if (quote != null && jdbc.update("""
                UPDATE purchase_order SET agent_decision_id=?, agent_budget=?
                WHERE id=? AND agent_decision_id IS NULL
                """, quote.decisionId(), quote.budget(), order.getId()) != 1) {
            throw new BusinessException("无法保存原始采购预算。");
        }
    }

    private void amendPending(PurchaseOrderWithDetails order) {
        var quote = order.getQuote();
        record Original(String number, String decision, BigDecimal budget) {}
        Original original = jdbc.query("""
                SELECT order_number,agent_decision_id,agent_budget FROM purchase_order
                WHERE id=? AND deleted=0 FOR UPDATE
                """, rs -> rs.next() ? new Original(rs.getString(1), rs.getString(2), rs.getBigDecimal(3)) : null,
                order.getId());
        if (original == null || !quote.originalDecisionId().equals(original.decision()) || original.budget() == null) {
            throw new DocumentConflictException("ORIGINAL_ORDER_REQUIRED", "无法核对原单和预算，未修改明细。");
        }
        verifyQuote(order);
        if (quote.unitPrice().multiply(BigDecimal.valueOf(quote.quantity())).compareTo(original.budget()) > 0) {
            throw new DocumentConflictException("ORIGINAL_BUDGET_EXCEEDED", "修改后金额超过原采购预算，未修改明细。");
        }
        order.setQuote(null);
        if (!purchaseOrderService.updateById(order)) throw new BusinessException(ResultCode.DATA_NOT_EXISTS);
        order.setOrderNumber(original.number());
        order.setStatus(1);
    }

    private void verifyQuote(PurchaseOrderWithDetails order) {
        var quote = order.getQuote();
        var items = order.getOrderDetail();
        if (quote == null || quote.decisionId() == null || !quote.decisionId().matches("DEC-[A-Za-z0-9_-]{1,28}")
                || quote.expiresAtEpochMs() == null || quote.partQuoteRevision() == null
                || quote.supplierQuoteRevision() == null || items == null || items.size() != 1) {
            throw new DocumentConflictException("QUOTE_REQUIRED", "缺少已确认的单项报价，请重新比价并确认。");
        }
        var item = items.get(0);
        if (item == null || item.getPartId() == null || !item.getPartId().equals(quote.partId())
                || item.getQuantity() == null || !item.getQuantity().equals(quote.quantity())
                || item.getUnitPrice() == null || quote.unitPrice() == null
                || item.getUnitPrice().compareTo(quote.unitPrice()) != 0) {
            throw new DocumentConflictException("QUOTE_CHANGED", "订单明细与确认的报价不一致，请重新比价并确认。");
        }

        if (quote.budget() != null && (quote.budget().scale() > 2 || quote.budget().signum() <= 0
                || item.getUnitPrice().multiply(BigDecimal.valueOf(item.getQuantity())).compareTo(quote.budget()) > 0)) {
            throw new DocumentConflictException("QUOTE_CHANGED", "明细超过本次报价预算，未写入订单。");
        }

        // A locking read sees the latest committed terms and protects them until the order commits.
        boolean matches = Boolean.TRUE.equals(jdbc.query("""
                SELECT p.part_code,p.name,p.model,p.manufacturer,p.manufacturer_part_number,p.package_type,
                       p.temperature_grade,p.specification,p.unit,
                       p.purchase_price,p.min_order_quantity,p.lead_time_days,p.supplier_id,
                       p.quote_revision AS part_revision,s.quote_revision AS supplier_revision,
                       s.name AS supplier_name,s.credit_rating
                FROM part p
                JOIN supplier s ON s.id=p.supplier_id AND s.deleted=0 AND s.status=1
                JOIN inventory i ON i.part_id=p.id AND i.deleted=0 AND i.safety_stock IS NOT NULL
                WHERE p.id=? AND p.deleted=0 AND p.purchase_price>0 AND p.min_order_quantity>0 AND p.lead_time_days>0
                FOR SHARE
                """, rs -> rs.next()
                        && rs.getLong("part_revision") == quote.partQuoteRevision()
                        && rs.getLong("supplier_revision") == quote.supplierQuoteRevision()
                        && rs.getBigDecimal("purchase_price").compareTo(quote.unitPrice()) == 0
                        && Objects.equals(rs.getLong("supplier_id"), quote.supplierId())
                        && Objects.equals(rs.getString("supplier_name"), quote.supplierName())
                        && Objects.equals(rs.getString("credit_rating"), quote.creditRating())
                        && Objects.equals(rs.getInt("min_order_quantity"), quote.minOrderQuantity())
                        && item.getQuantity() >= rs.getInt("min_order_quantity")
                        && Objects.equals(rs.getInt("lead_time_days"), quote.leadTimeDays())
                        && Objects.equals(rs.getString("part_code"), quote.partCode())
                        && Objects.equals(rs.getString("name"), quote.partName())
                        && Objects.equals(rs.getString("model"), quote.model())
                        && Objects.equals(rs.getString("manufacturer"), quote.manufacturer())
                        && Objects.equals(rs.getString("manufacturer_part_number"), quote.manufacturerPartNumber())
                        && Objects.equals(rs.getString("package_type"), quote.packageType())
                        && Objects.equals(rs.getString("temperature_grade"), quote.temperatureGrade())
                        && Objects.equals(rs.getString("specification"), quote.specification())
                        && Objects.equals(rs.getString("unit"), quote.unit()), item.getPartId()));
        if (System.currentTimeMillis() >= quote.expiresAtEpochMs()) {
            throw new DocumentConflictException("QUOTE_EXPIRED", "报价已过期，本次申请未执行，请重新比价并确认。");
        }
        if (!matches) {
            throw new DocumentConflictException("QUOTE_CHANGED",
                    "物料、价格或供应条件已变化，本次申请未执行，请重新比价并确认。");
        }
    }

    /** Read-only reconciliation contract; never creates or releases an order reservation. */
    public Lookup lookup(String key) {
        if (key == null || key.isBlank() || key.length() > 128
                || !key.matches("[A-Za-z0-9._:-]{8,128}")) {
            throw new BusinessException("Idempotency-Key 格式无效（需为 8-128 位安全字符）");
        }
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT response_json,status FROM api_idempotency WHERE idempotency_key=?
                """, key.trim());
        if (rows.isEmpty()) return new Lookup("ABSENT", null);
        Map<String, Object> record = rows.get(0);
        String status = String.valueOf(record.get("status"));
        Object responseJson = record.get("response_json");
        if (!"COMPLETED".equals(status) || responseJson == null) {
            return new Lookup("PROCESSING", null);
        }
        try {
            PurchaseOrderWithDetails saved = objectMapper.readValue(
                    String.valueOf(responseJson), PurchaseOrderWithDetails.class);
            return new Lookup("COMPLETED", saved);
        } catch (JsonProcessingException exception) {
            throw new BusinessException("幂等响应读取失败", exception);
        }
    }

    private void complete(String key, PurchaseOrderWithDetails order) {
        int changed = jdbc.update("""
                UPDATE api_idempotency SET resource_id=?,response_json=?,status='COMPLETED',updated_at=NOW()
                WHERE idempotency_key=? AND status IN ('RESERVED','PROCESSING')
                """, order.getId(), json(order), key);
        if (changed != 1) throw new BusinessException("订单确认失败，请核对后重试");
    }

    private PurchaseOrderWithDetails reconcile(PurchaseOrderWithDetails order, Object linkedId) {
        List<PurchaseOrderWithDetails> existing = jdbc.query(
                "SELECT * FROM purchase_order WHERE order_number=? FOR UPDATE",
                new BeanPropertyRowMapper<>(PurchaseOrderWithDetails.class), order.getOrderNumber());
        if (existing.isEmpty() && linkedId == null) return null;
        var conflict = new BusinessException("订单记录与原申请不一致，请核对订单后再操作");
        if (existing.size() != 1) throw conflict;
        PurchaseOrderWithDetails saved = existing.get(0);
        if (order.getCreatedBy() == null || !order.getCreatedBy().equals(saved.getCreatedBy())
                || !Objects.equals(order.getOrderNumber(), saved.getOrderNumber())
                || !Objects.equals(order.getExpectedDeliveryDate(), saved.getExpectedDeliveryDate())
                || !Objects.equals(order.getRemark(), saved.getRemark())
                || !Integer.valueOf(0).equals(saved.getDeleted())
                || (linkedId != null && !saved.getId().equals(((Number)linkedId).longValue()))) throw conflict;
        List<OrderDetailWithPart> items = jdbc.query(
                "SELECT * FROM order_detail WHERE order_id=? AND deleted=0 ORDER BY id FOR UPDATE",
                new BeanPropertyRowMapper<>(OrderDetailWithPart.class), saved.getId());
        if (items.isEmpty() || order.getOrderDetail() == null || items.size() != order.getOrderDetail().size())
            throw conflict;
        for (int i=0; i<items.size(); i++) {
            var item = items.get(i);
            var wanted = order.getOrderDetail().get(i);
            if (wanted == null || !Objects.equals(item.getPartId(), wanted.getPartId())
                    || !Objects.equals(item.getQuantity(), wanted.getQuantity())
                    || !Objects.equals(item.getRemark(), wanted.getRemark()) || wanted.getUnitPrice() == null
                    || item.getUnitPrice() == null || item.getUnitPrice().compareTo(wanted.getUnitPrice()) != 0) throw conflict;
        }
        saved.setOrderDetail(items);
        return saved;
    }

    private Outcome replay(Map<String,Object> record) {
        if (!"COMPLETED".equals(record.get("status")) || record.get("response_json") == null) {
            throw new BusinessException("相同订单请求正在处理中，请稍后重试");
        }
        try {
            PurchaseOrderWithDetails saved = objectMapper.readValue(String.valueOf(record.get("response_json")), PurchaseOrderWithDetails.class);
            metrics.counter("chipsupply.idempotency.replayed").increment();
            return new Outcome(saved, true);
        } catch (JsonProcessingException exception) {
            throw new BusinessException("幂等响应读取失败", exception);
        }
    }

    private String hash(PurchaseOrderWithDetails order) {
        try {
            byte[] bytes = objectMapper.writeValueAsString(order).getBytes(StandardCharsets.UTF_8);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (Exception exception) {
            throw new BusinessException("订单摘要生成失败", exception);
        }
    }

    private String json(PurchaseOrderWithDetails order) {
        try { return objectMapper.writeValueAsString(order); }
        catch (JsonProcessingException exception) { throw new BusinessException("订单响应序列化失败", exception); }
    }
}
