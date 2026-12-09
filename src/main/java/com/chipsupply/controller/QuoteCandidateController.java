package com.chipsupply.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.chipsupply.common.Result;
import com.chipsupply.common.exception.DocumentConflictException;
import com.chipsupply.entity.Inventory;
import com.chipsupply.entity.Part;
import com.chipsupply.entity.Supplier;
import com.chipsupply.mapper.InventoryMapper;
import com.chipsupply.mapper.SupplierMapper;
import com.chipsupply.service.PartService;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/procurement")
@RequiredArgsConstructor
public class QuoteCandidateController {
    private static final int MAX_CANDIDATES = 100;

    private final PartService partService;
    private final InventoryMapper inventoryMapper;
    private final SupplierMapper supplierMapper;

    @GetMapping("/quote-candidates")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Result<QuoteCandidates> quoteCandidates(@RequestParam(defaultValue = "") String name) {
        if (name.isBlank()) {
            return Result.paramError("请输入物料名称、编码、型号或制造商料号。");
        }

        // Read one extra match so an overly broad search never yields a partial quote.
        List<Part> matches = partService.pageParts(new Page<>(1, MAX_CANDIDATES + 1, false),
                name.strip(), null, null).getRecords();
        if (matches.size() > MAX_CANDIDATES) {
            throw new DocumentConflictException("TOO_MANY_CANDIDATES",
                    "匹配的候选物料超过 " + MAX_CANDIDATES + " 个，请使用更精确的型号或料号。");
        }
        if (matches.isEmpty()) {
            return Result.success(new QuoteCandidates(List.of(), Map.of(), Map.of()));
        }

        List<Long> partIds = matches.stream().map(Part::getId).toList();
        List<Long> supplierIds = matches.stream().map(Part::getSupplierId).filter(Objects::nonNull).distinct().toList();
        List<Supplier> suppliers = supplierIds.isEmpty() ? List.of() : supplierMapper.selectBatchIds(supplierIds);
        List<Inventory> inventories = inventoryMapper.selectList(new LambdaQueryWrapper<Inventory>()
                .select(Inventory::getPartId, Inventory::getCurrentQuantity, Inventory::getSafetyStock,
                        Inventory::getWarehouseLocation)
                .in(Inventory::getPartId, partIds));

        return Result.success(new QuoteCandidates(
                matches.stream().map(part -> new QuotePart(part.getId(), part.getPartCode(), part.getName(),
                        part.getModel(), part.getPurchasePrice(), part.getSupplierId(), part.getMinOrderQuantity(),
                        part.getLeadTimeDays())).toList(),
                suppliers.stream().collect(Collectors.toMap(Supplier::getId, supplier -> new QuoteSupplier(
                        supplier.getId(), supplier.getName(), supplier.getCreditRating(), supplier.getStatus()))),
                inventories.stream().collect(Collectors.toMap(Inventory::getPartId, inventory -> new QuoteInventory(
                        inventory.getPartId(), inventory.getCurrentQuantity(), inventory.getSafetyStock(),
                        inventory.getWarehouseLocation())))));
    }

    public record QuoteCandidates(List<QuotePart> parts, Map<Long, QuoteSupplier> suppliers,
                                  Map<Long, QuoteInventory> inventories) {}

    public record QuotePart(Long id, String partCode, String name, String model, BigDecimal purchasePrice,
                            Long supplierId, Integer minOrderQuantity, Integer leadTimeDays) {}

    public record QuoteSupplier(Long id, String name, String creditRating, Integer status) {}

    public record QuoteInventory(Long partId, Integer currentQuantity, Integer safetyStock, String warehouseLocation) {}
}
