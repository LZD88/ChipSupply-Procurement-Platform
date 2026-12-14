package com.chipsupply.service;

import com.chipsupply.common.enums.OrderStatusEnum;
import com.chipsupply.common.exception.DocumentConflictException;
import com.chipsupply.mapper.PurchaseOrderMapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class GoodsReceiptBatchService {
    private static final int PURCHASING = OrderStatusEnum.PURCHASING.getCode();
    private static final int STORED = OrderStatusEnum.STORED.getCode();
    private final JdbcTemplate jdbc;
    private final PurchaseOrderMapper orders;
    private final InventoryService inventory;
    private final BusinessEventService events;
    private final ObjectMapper json;

    public record ReceiptLine(@NotNull @Positive Long orderDetailId, @NotNull @Positive Integer quantity) {}
    public record ReceiptRequest(@NotBlank @Size(max = 50) String receiptNumber,
                                 @NotBlank @Size(max = 100) String receiver,
                                 @NotBlank @Size(max = 100) String location,
                                 @NotNull @Size(min = 1, max = 200) List<@NotNull @Valid ReceiptLine> lines) {}
    public record BatchResult(String receiptNumber, int orderStatus, long remainingQuantity, boolean replayed) {}

    private record OrderLine(long id, long partId, int quantity, BigDecimal unitPrice, long received) {
        long remaining() { return quantity - received; }
    }
    private record Posting(long orderDetailId, long partId, int quantity, BigDecimal amount) {}

    @Transactional(readOnly = true)
    public Map<String, Object> get(Long orderId) {
        Integer status = jdbc.query("SELECT status FROM purchase_order WHERE id=? AND deleted=0",
                rs -> rs.next() ? rs.getInt(1) : null, orderId);
        if (status == null) throw notFound();
        List<Map<String, Object>> batches = jdbc.queryForList("""
                SELECT b.id,b.receipt_number AS receiptNumber,b.received_at AS receivedAt,
                       b.receiver,b.warehouse_location AS location,SUM(l.quantity) AS quantity,SUM(l.amount) AS amount
                FROM goods_receipt_batch b JOIN goods_receipt_batch_line l ON l.batch_id=b.id
                WHERE b.order_id=? GROUP BY b.id ORDER BY b.received_at DESC,b.id DESC
                """, orderId);
        boolean legacy = batches.isEmpty() && hasReceipt(orderId);
        // A legacy draft is not inventory. Only a stored legacy order has already posted every line.
        boolean legacyPosted = legacy && status == STORED;
        List<Map<String, Object>> lines = jdbc.queryForList("""
                SELECT d.id AS orderDetailId,d.part_id AS partId,p.name AS partName,d.quantity AS orderedQuantity,
                       CASE WHEN ? THEN d.quantity ELSE COALESCE(SUM(bl.quantity),0) END AS receivedQuantity,
                       CASE WHEN ? THEN 0 ELSE d.quantity-COALESCE(SUM(bl.quantity),0) END AS remainingQuantity
                FROM order_detail d JOIN part p ON p.id=d.part_id
                LEFT JOIN goods_receipt_batch_line bl ON bl.order_detail_id=d.id
                WHERE d.order_id=? AND d.deleted=0 GROUP BY d.id,p.name ORDER BY d.id
                """, legacyPosted, legacyPosted, orderId);
        return Map.of("orderId", orderId, "orderStatus", status, "legacyReceipt", legacy,
                "lines", lines, "batches", batches);
    }

    @Transactional(rollbackFor = Exception.class)
    public BatchResult receive(Long orderId, ReceiptRequest request) {
        var order = orders.lockById(orderId);
        if (order == null) throw notFound();

        List<ReceiptLine> requested = request.lines().stream()
                .sorted(Comparator.comparing(ReceiptLine::orderDetailId)).toList();
        String receiptNumber = request.receiptNumber().strip();
        String receiver = request.receiver().strip();
        String location = request.location().strip();
        String hash = fingerprint(receiver, location, requested);
        List<OrderLine> lines = orderLines(orderId);
        long remaining = lines.stream().mapToLong(OrderLine::remaining).sum();
        List<Map<String, Object>> existing = jdbc.queryForList("""
                SELECT order_id,receipt_number,request_hash FROM goods_receipt_batch WHERE receipt_number=?
                """, receiptNumber);
        if (!existing.isEmpty()) {
            var prior = existing.get(0);
            if (((Number) prior.get("order_id")).longValue() != orderId || !hash.equals(prior.get("request_hash"))) {
                throw receiptNumberConflict();
            }
            return new BatchResult((String) prior.get("receipt_number"), order.getStatus(), remaining, true);
        }

        if (order.getStatus() != PURCHASING) {
            throw new DocumentConflictException("RECEIPT_ORDER_STATE", "只有采购中的订单可以登记分批收货。");
        }
        if (lines.stream().noneMatch(line -> line.received() > 0) && hasReceipt(orderId)) {
            throw new DocumentConflictException("RECEIPT_LEGACY_EXISTS", "此订单已有整单收货凭证，请沿原流程完成入库。");
        }

        Map<Long, OrderLine> available = new HashMap<>();
        lines.forEach(line -> available.put(line.id(), line));
        List<Posting> postings = new ArrayList<>();
        long received = 0;
        BigDecimal amount = BigDecimal.ZERO;
        for (ReceiptLine item : requested) {
            OrderLine line = available.remove(item.orderDetailId());
            if (line == null || item.quantity() > line.remaining()) {
                throw new DocumentConflictException("RECEIPT_QUANTITY_CONFLICT",
                        "收货明细不能重复、跨订单或超过剩余数量，请刷新后核对。");
            }
            BigDecimal lineAmount = line.unitPrice().multiply(BigDecimal.valueOf(item.quantity()));
            postings.add(new Posting(line.id(), line.partId(), item.quantity(), lineAmount));
            received += item.quantity();
            amount = amount.add(lineAmount);
        }

        LocalDateTime receivedAt = LocalDateTime.now();
        try {
            jdbc.update("""
                    INSERT INTO goods_receipt_batch(order_id,receipt_number,received_at,receiver,warehouse_location,request_hash)
                    VALUES(?,?,?,?,?,?)
                    """, orderId, receiptNumber, receivedAt, receiver, location, hash);
        } catch (DuplicateKeyException conflict) {
            throw receiptNumberConflict();
        }
        Long batchId = jdbc.queryForObject("SELECT id FROM goods_receipt_batch WHERE receipt_number=?",
                Long.class, receiptNumber);
        jdbc.batchUpdate("""
                INSERT INTO goods_receipt_batch_line(batch_id,order_detail_id,order_id,quantity,amount) VALUES(?,?,?,?,?)
                """, postings.stream()
                .map(line -> new Object[]{batchId, line.orderDetailId(), orderId, line.quantity(), line.amount()}).toList());

        // Lock inventory rows in a consistent material order across independent orders.
        for (Posting line : postings.stream().sorted(Comparator.comparingLong(Posting::partId)).toList()) {
            if (!inventory.inbound(line.partId(), line.quantity(), location)) {
                throw new DocumentConflictException("RECEIPT_INVENTORY_CONFLICT", "库存入账未完成，本批已回滚。");
            }
        }
        remaining -= received;
        boolean complete = remaining == 0;
        projectReceipt(orderId, received, amount, receiver, location, receivedAt, complete);
        events.record("GOODS_RECEIPT_CONFIRMED", "PURCHASE_ORDER", orderId, orderId, "warehouse-service",
                complete ? "分批收货已收齐，订单完成入库" : "一批物料已收货入库",
                Map.of("receiptNumber", receiptNumber, "quantity", received, "amount", amount,
                        "remainingQuantity", remaining));
        if (complete) {
            if (orders.transitionStatus(orderId, PURCHASING, STORED) != 1) {
                throw new DocumentConflictException("ORDER_STATE_CONFLICT", "订单状态已改变，请刷新后重试。");
            }
            events.record("ORDER_STATUS_CHANGED", "PURCHASE_ORDER", orderId, orderId, "workflow-service",
                    "订单全部收齐，状态变为已入库", Map.of("from", PURCHASING, "to", STORED));
        }
        return new BatchResult(receiptNumber, complete ? STORED : PURCHASING, remaining, false);
    }

    private List<OrderLine> orderLines(Long orderId) {
        return jdbc.query("""
                SELECT d.id,d.part_id,d.quantity,d.unit_price,COALESCE(SUM(l.quantity),0) AS received
                FROM order_detail d LEFT JOIN goods_receipt_batch_line l ON l.order_detail_id=d.id
                WHERE d.order_id=? AND d.deleted=0 GROUP BY d.id
                """, (rs, row) -> new OrderLine(rs.getLong("id"), rs.getLong("part_id"),
                rs.getInt("quantity"), rs.getBigDecimal("unit_price"), rs.getLong("received")), orderId);
    }

    private boolean hasReceipt(Long orderId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM goods_receipt WHERE order_id=?)", Boolean.class, orderId));
    }

    private void projectReceipt(Long orderId, long quantity, BigDecimal amount, String receiver, String location,
                                LocalDateTime receivedAt, boolean complete) {
        String status = complete ? "CONFIRMED" : "PARTIAL";
        int updated = jdbc.update("""
                UPDATE goods_receipt SET received_quantity=received_quantity+?,received_amount=received_amount+?,
                    received_at=?,warehouse_location=?,receiver=?,status=?
                WHERE order_id=?
                """, quantity, amount, receivedAt, location, receiver, status, orderId);
        if (updated == 0) {
            jdbc.update("""
                    INSERT INTO goods_receipt(receipt_number,order_id,received_quantity,received_amount,
                                              received_at,warehouse_location,receiver,status,remark)
                    VALUES(?,?,?,?,?,?,?,?,'分批收货汇总')
                    """, "GR-BATCH-" + orderId, orderId, quantity, amount, receivedAt, location, receiver, status);
        }
    }

    private String fingerprint(String receiver, String location, List<ReceiptLine> lines) {
        try {
            byte[] payload = json.writeValueAsBytes(List.of(receiver, location, lines));
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(payload));
        } catch (JsonProcessingException | NoSuchAlgorithmException error) {
            throw new IllegalStateException("无法生成收货请求摘要", error);
        }
    }

    private static DocumentConflictException receiptNumberConflict() {
        return new DocumentConflictException("RECEIPT_NUMBER_CONFLICT", "此收货单号已用于另一笔提交，请核对原单据。");
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "采购订单不存在");
    }
}
