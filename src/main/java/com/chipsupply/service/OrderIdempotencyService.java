package com.chipsupply.service;

import com.chipsupply.common.enums.ResultCode;
import com.chipsupply.common.exception.BusinessException;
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
            if (!purchaseOrderService.createOrder(order)) throw new BusinessException(ResultCode.DATA_EXISTS);
            return new Outcome(order, false);
        }
        String normalized = key.trim();
        if (normalized.length() > 128 || !normalized.matches("[A-Za-z0-9._:-]{8,128}")) {
            throw new BusinessException("Idempotency-Key 格式无效（需为 8-128 位安全字符）");
        }
        String hash = hash(order);
        // The unique key serializes retries. This provisional row and the order commit together.
        try {
            jdbc.update("""
                INSERT INTO api_idempotency(idempotency_key,request_hash,resource_type,status,expires_at)
                VALUES (?,?,'PURCHASE_ORDER','RESERVED',NOW()+INTERVAL 1 DAY)
                ON DUPLICATE KEY UPDATE id=id
                """, normalized, hash);
        } catch (org.springframework.dao.PessimisticLockingFailureException locked) {
            throw new BusinessException("相同订单请求正在处理中，请稍后重试", locked);
        }
        Map<String,Object> record = jdbc.queryForMap("""
                SELECT request_hash,resource_id,response_json,status,resource_type,
                       IF(updated_at <= NOW()-INTERVAL 2 MINUTE OR expires_at<=NOW(),1,0) AS stale
                FROM api_idempotency WHERE idempotency_key=? FOR UPDATE
                """, normalized);
        if (!hash.equals(record.get("request_hash")) || !"PURCHASE_ORDER".equals(record.get("resource_type"))) {
            metrics.counter("chipsupply.idempotency.conflicts").increment();
            throw new BusinessException("同一 Idempotency-Key 不可用于不同的订单内容");
        }
        String status = String.valueOf(record.get("status"));
        if ("COMPLETED".equals(status)) return replay(record);
        if (!"RESERVED".equals(status)) {
            if (!"PROCESSING".equals(status) || ((Number) record.get("stale")).intValue() != 1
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
        if (!purchaseOrderService.createOrder(order)) throw new BusinessException(ResultCode.DATA_EXISTS);
        complete(normalized, order);
        metrics.counter("chipsupply.idempotency.created").increment();
        return new Outcome(order, false);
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
