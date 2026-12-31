package com.chipsupply.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.chipsupply.common.PageResult;
import com.chipsupply.common.Result;
import com.chipsupply.common.enums.ResultCode;
import com.chipsupply.dto.OrderDetailWithPartAndSupplier;
import com.chipsupply.entity.OrderDetail;
import com.chipsupply.entity.OrderDetailWithPart;
import com.chipsupply.entity.Part;
import com.chipsupply.entity.PurchaseOrder;
import com.chipsupply.entity.PurchaseOrderWithDetails;
import com.chipsupply.mapper.OrderDetailMapper;
import com.chipsupply.mapper.PartMapper;
import com.chipsupply.service.PurchaseOrderService;
import com.chipsupply.audit.Auditable;
import com.chipsupply.common.enums.OrderStatusEnum;
import com.chipsupply.security.AuthenticatedUser;
import com.chipsupply.security.AgentOrderPolicy;
import com.chipsupply.service.OrderIdempotencyService;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 采购订单控制器
 */
@Tag(name = "采购订单管理")
@RestController
@RequestMapping("/api/orders")
@RequiredArgsConstructor
@Validated
public class PurchaseOrderController {

    private final PurchaseOrderService purchaseOrderService;
    private final OrderDetailMapper orderDetailMapper;
    private final PartMapper partMapper;
    private final AgentOrderPolicy agentOrderPolicy;
    private final OrderIdempotencyService idempotencyService;

    /**
     * 创建采购订单
     */
    @Operation(summary = "创建采购订单")
    @PostMapping("/create")
    @Auditable(action = "ORDER_CREATE", resourceType = "PURCHASE_ORDER")
    public Result<PurchaseOrderWithDetails> create(@Valid @RequestBody PurchaseOrderWithDetails order,
                                                   @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
                                                   @RequestHeader(name = "X-Request-Id", required = false) String auditReference,
                                                   HttpServletResponse response,
                                                   @AuthenticationPrincipal AuthenticatedUser user) {
        agentOrderPolicy.enforceCreate(order, user);
        order.setCreatedBy(user.id());
        OrderIdempotencyService.Outcome outcome = idempotencyService.create(idempotencyKey, order);
        response.setHeader("Idempotency-Replayed", Boolean.toString(outcome.replayed()));
        if (auditReference != null && !auditReference.isBlank()) {
            // AuditService stores the same request header in audit_log.request_id.
            response.setHeader("X-ERP-Audit-Ref", auditReference);
        }
        return Result.success(outcome.order());
    }

    @Operation(summary = "查询订单幂等结果（协调专用）")
    @GetMapping("/idempotency/{key:.+}")
    public Result<Map<String, Object>> idempotencyOutcome(@PathVariable String key) {
        OrderIdempotencyService.Lookup lookup = idempotencyService.lookup(key);
        Map<String, Object> data = new HashMap<>();
        data.put("status", lookup.status());
        if (lookup.order() != null) data.put("order", lookup.order());
        return Result.success(data);
    }

    /**
     * 更新采购订单
     */
    @Operation(summary = "更新采购订单")
    @PutMapping("/update/{id}")
    @Auditable(action = "ORDER_UPDATE", resourceType = "PURCHASE_ORDER")
    public Result<PurchaseOrderWithDetails> update(
            @Parameter(description = "订单ID") @PathVariable Long id,
            @RequestBody PurchaseOrderWithDetails order,
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
            HttpServletResponse response,
            @AuthenticationPrincipal AuthenticatedUser user) {
        agentOrderPolicy.enforceUpdate(order, user);
        order.setId(id);
        if (order.isQuoteRequired()) {
            OrderIdempotencyService.Outcome outcome = idempotencyService.amend(idempotencyKey, order);
            response.setHeader("Idempotency-Replayed", Boolean.toString(outcome.replayed()));
            return Result.success(outcome.order());
        }
        boolean success = purchaseOrderService.updateById(order);
        if (!success) {
            return Result.error(ResultCode.DATA_NOT_EXISTS);
        }
        return Result.success(order);
    }

    /**
     * 删除采购订单（逻辑删除）
     */
    @Operation(summary = "删除采购订单")
    @DeleteMapping("/delete/{id}")
    @Auditable(action = "ORDER_DELETE", resourceType = "PURCHASE_ORDER")
    public Result<Void> delete(@Parameter(description = "订单ID") @PathVariable Long id) {
        boolean success = purchaseOrderService.removeById(id);
        if (!success) {
            return Result.error(ResultCode.DATA_NOT_EXISTS);
        }
        return Result.success();
    }

    /**
     * 获取单个订单（包含订单明细和芯片物料详情）
     */
    @Operation(summary = "获取单个订单")
    @GetMapping("/get/{id}")
    public Result<PurchaseOrderWithDetails> getById(@Parameter(description = "订单ID") @PathVariable Long id) {
        PurchaseOrder order = purchaseOrderService.getById(id);
        if (order == null) {
            return Result.error(ResultCode.DATA_NOT_EXISTS);
        }

        // 构建带详情的订单对象
        PurchaseOrderWithDetails orderWithDetails = new PurchaseOrderWithDetails();
        // 复制订单基本信息
        orderWithDetails.setId(order.getId());
        orderWithDetails.setOrderNumber(order.getOrderNumber());
        orderWithDetails.setOrderRevision(order.getOrderRevision());
        orderWithDetails.setTotalAmount(order.getTotalAmount());
        orderWithDetails.setStatus(order.getStatus());
        orderWithDetails.setOrderTime(order.getOrderTime());
        orderWithDetails.setExpectedDeliveryDate(order.getExpectedDeliveryDate());
        orderWithDetails.setActualDeliveryDate(order.getActualDeliveryDate());
        orderWithDetails.setCreatedBy(order.getCreatedBy());
        orderWithDetails.setRemark(order.getRemark());
        orderWithDetails.setDeleted(order.getDeleted());
        orderWithDetails.setCreateTime(order.getCreateTime());
        orderWithDetails.setUpdateTime(order.getUpdateTime());

        // 查询订单明细
        List<OrderDetail> details = orderDetailMapper.selectList(
                new LambdaQueryWrapper<OrderDetail>()
                        .eq(OrderDetail::getOrderId, id)
        );

        // 构建带芯片物料详情的订单明细列表
        List<OrderDetailWithPart> detailWithParts = new ArrayList<>();
        for (OrderDetail detail : details) {
            OrderDetailWithPart detailWithPart = new OrderDetailWithPart();
            // 复制明细基本信息
            detailWithPart.setId(detail.getId());
            detailWithPart.setOrderId(detail.getOrderId());
            detailWithPart.setPartId(detail.getPartId());
            detailWithPart.setQuantity(detail.getQuantity());
            detailWithPart.setUnitPrice(detail.getUnitPrice());
            detailWithPart.setSubtotal(detail.getSubtotal());
            detailWithPart.setRemark(detail.getRemark());
            detailWithPart.setDeleted(detail.getDeleted());
            detailWithPart.setCreateTime(detail.getCreateTime());
            detailWithPart.setUpdateTime(detail.getUpdateTime());

            // 查询芯片物料详情
            Part part = partMapper.selectById(detail.getPartId());
            detailWithPart.setPartDetail(part);

            detailWithParts.add(detailWithPart);
        }

        orderWithDetails.setOrderDetail(detailWithParts);
        return Result.success(orderWithDetails);
    }

    /**
     * 获取订单详情（包含明细）
     */
    @Operation(summary = "获取订单详情")
    @GetMapping("/details/{id}")
    public Result<Map<String, Object>> getOrderDetails(@Parameter(description = "订单ID") @PathVariable Long id) {
        PurchaseOrder order = purchaseOrderService.getById(id);
        if (order == null) {
            return Result.error(ResultCode.DATA_NOT_EXISTS);
        }

        List<OrderDetail> details = orderDetailMapper.selectList(
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<OrderDetail>()
                        .eq(OrderDetail::getOrderId, id)
        );

        Map<String, Object> result = new HashMap<>();
        result.put("order", order);
        result.put("details", details);
        return Result.success(result);
    }

    /**
     * 分页查询订单（包含订单明细和芯片物料详情）
     */
    @Operation(summary = "分页查询订单")
    @GetMapping("/page")
    public Result<PageResult<PurchaseOrderWithDetails>> page(
            @Parameter(description = "当前页码") @RequestParam(defaultValue = "1") Long current,
            @Parameter(description = "每页大小") @RequestParam(defaultValue = "10") Long size,
            @Parameter(description = "订单编号") @RequestParam(required = false) String orderNumber,
            @Parameter(description = "订单状态") @RequestParam(required = false) Integer status,
            @Parameter(description = "开始日期") @RequestParam(required = false) @DateTimeFormat(pattern = "yyyy-MM-dd") LocalDate startDate,
            @Parameter(description = "结束日期") @RequestParam(required = false) @DateTimeFormat(pattern = "yyyy-MM-dd") LocalDate endDate) {
        Page<PurchaseOrder> page = new Page<>(current, size);
        Page<PurchaseOrder> result = purchaseOrderService.pageOrders(page, orderNumber, status, startDate, endDate);

        // 将普通订单转换为带详情的订单列表
        List<PurchaseOrderWithDetails> orderWithDetailsList = new ArrayList<>();
        for (PurchaseOrder order : result.getRecords()) {
            PurchaseOrderWithDetails orderWithDetails = new PurchaseOrderWithDetails();
            // 复制订单基本信息
            orderWithDetails.setId(order.getId());
            orderWithDetails.setOrderNumber(order.getOrderNumber());
            orderWithDetails.setTotalAmount(order.getTotalAmount());
            orderWithDetails.setStatus(order.getStatus());
            orderWithDetails.setOrderTime(order.getOrderTime());
            orderWithDetails.setExpectedDeliveryDate(order.getExpectedDeliveryDate());
            orderWithDetails.setActualDeliveryDate(order.getActualDeliveryDate());
            orderWithDetails.setCreatedBy(order.getCreatedBy());
            orderWithDetails.setRemark(order.getRemark());
            orderWithDetails.setDeleted(order.getDeleted());
            orderWithDetails.setCreateTime(order.getCreateTime());
            orderWithDetails.setUpdateTime(order.getUpdateTime());

            // 查询订单明细
            List<OrderDetail> details = orderDetailMapper.selectList(
                    new LambdaQueryWrapper<OrderDetail>()
                            .eq(OrderDetail::getOrderId, order.getId())
            );

            // 构建带芯片物料详情的订单明细列表
            List<OrderDetailWithPart> detailWithParts = new ArrayList<>();
            for (OrderDetail detail : details) {
                OrderDetailWithPart detailWithPart = new OrderDetailWithPart();
                // 复制明细基本信息
                detailWithPart.setId(detail.getId());
                detailWithPart.setOrderId(detail.getOrderId());
                detailWithPart.setPartId(detail.getPartId());
                detailWithPart.setQuantity(detail.getQuantity());
                detailWithPart.setUnitPrice(detail.getUnitPrice());
                detailWithPart.setSubtotal(detail.getSubtotal());
                detailWithPart.setRemark(detail.getRemark());
                detailWithPart.setDeleted(detail.getDeleted());
                detailWithPart.setCreateTime(detail.getCreateTime());
                detailWithPart.setUpdateTime(detail.getUpdateTime());

                // 查询芯片物料详情
                Part part = partMapper.selectById(detail.getPartId());
                detailWithPart.setPartDetail(part);

                detailWithParts.add(detailWithPart);
            }

            orderWithDetails.setOrderDetail(detailWithParts);
            orderWithDetailsList.add(orderWithDetails);
        }

        // 构建分页结果
        PageResult<PurchaseOrderWithDetails> pageResult = new PageResult<>();
        pageResult.setTotal(result.getTotal());
        pageResult.setPages(result.getPages());
        pageResult.setCurrent(result.getCurrent());
        pageResult.setSize(result.getSize());
        pageResult.setRecords(orderWithDetailsList);

        return Result.success(pageResult);
    }

    /**
     * 更新订单状态
     */
    @Operation(summary = "更新订单状态")
    @PatchMapping("/update-status/{id}")
    @Auditable(action = "ORDER_STATUS_TRANSITION", resourceType = "PURCHASE_ORDER")
    public Result<Void> updateStatus(
            @Parameter(description = "订单ID") @PathVariable Long id,
            @Parameter(description = "新状态") @RequestParam Integer status,
            @Parameter(description = "整单入库库位；流转到已入库时必填") @RequestParam(required = false)
            @Size(max = 100) String warehouseLocation) {
        boolean success = purchaseOrderService.updateOrderStatus(id, status, warehouseLocation);
        if (!success) {
            return Result.error(ResultCode.DATA_NOT_EXISTS);
        }
        return Result.success();
    }

    @Operation(summary = "获取订单允许的下一状态")
    @GetMapping("/{id}/allowed-transitions")
    public Result<List<Map<String, Object>>> getAllowedTransitions(@PathVariable Long id) {
        if (purchaseOrderService.getById(id) == null) return Result.error(ResultCode.DATA_NOT_EXISTS);
        List<Map<String, Object>> transitions = purchaseOrderService.getAllowedTransitions(id).stream()
                .map(status -> Map.<String, Object>of("code", status.getCode(), "description", status.getDescription()))
                .toList();
        return Result.success(transitions);
    }

    /**
     * 获取采购统计
     */
    @Operation(summary = "获取采购统计")
    @GetMapping("/statistics")
    public Result<Map<String, Object>> getStatistics(
            @Parameter(description = "开始日期") @RequestParam(required = false) @DateTimeFormat(pattern = "yyyy-MM-dd") LocalDate startDate,
            @Parameter(description = "结束日期") @RequestParam(required = false) @DateTimeFormat(pattern = "yyyy-MM-dd") LocalDate endDate) {
        PurchaseOrderService.OrderStatistics statistics = purchaseOrderService.getOrderStatistics(startDate, endDate);

        Map<String, Object> result = new HashMap<>();
        result.put("totalOrders", statistics.getTotalOrders());
        result.put("totalAmount", statistics.getTotalAmount());
        result.put("completedOrders", statistics.getCompletedOrders());
        result.put("pendingOrders", statistics.getPendingOrders());
        return Result.success(result);
    }

    /**
     * 搜索订单明细（根据芯片物料名称和时间范围）
     * 时间参数支持两种格式：yyyy-MM-dd（自动补全00:00:00）或 yyyy-MM-dd HH:mm:ss
     */
    @Operation(summary = "搜索订单明细")
    @GetMapping("/search-details")
    public Result<List<OrderDetailWithPartAndSupplier>> searchOrderDetails(
            @Parameter(description = "芯片物料名称（模糊匹配）") @RequestParam(required = false) String partName,
            @Parameter(description = "开始时间（支持 yyyy-MM-dd 或 yyyy-MM-dd HH:mm:ss）") @RequestParam(required = false) String startDate,
            @Parameter(description = "结束时间（支持 yyyy-MM-dd 或 yyyy-MM-dd HH:mm:ss）") @RequestParam(required = false) String endDate) {
        LocalDateTime startDateTime = parseDateTime(startDate, true);
        LocalDateTime endDateTime = parseDateTime(endDate, false);
        List<OrderDetailWithPartAndSupplier> result = purchaseOrderService.searchOrderDetails(partName, startDateTime, endDateTime);
        return Result.success(result);
    }

    /**
     * 解析时间字符串，支持两种格式：
     * - yyyy-MM-dd（自动补全00:00:00或23:59:59）
     * - yyyy-MM-dd HH:mm:ss（直接使用）
     */
    private LocalDateTime parseDateTime(String dateStr, boolean isStart) {
        if (dateStr == null || dateStr.trim().isEmpty()) {
            return null;
        }
        dateStr = dateStr.trim();
        if (dateStr.length() == 10) {
            // 纯日期格式，补全时间
            DateTimeFormatter formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd");
            java.time.LocalDate date = java.time.LocalDate.parse(dateStr, formatter);
            return isStart ? date.atStartOfDay() : date.atTime(23, 59, 59);
        } else {
            // 日期时间格式
            DateTimeFormatter formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
            return LocalDateTime.parse(dateStr, formatter);
        }
    }
}
