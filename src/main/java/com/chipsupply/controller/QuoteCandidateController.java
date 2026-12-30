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
    private static final int ORDER_QUOTE_VERSION = 3;

    private final PartService partService;
    private final InventoryMapper inventoryMapper;
    private final SupplierMapper supplierMapper;

    @GetMapping("/quote-candidates")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Result<QuoteCandidates> quoteCandidates(@RequestParam(defaultValue = "") String name) {
        if (name.isBlank()) {
            return Result.paramError("请输入物料名称、编码、型号或制造商料号。");
        }

        List<Part> matches = findParts(name.strip());
        if (matches.size() > MAX_CANDIDATES) {
            throw new DocumentConflictException("TOO_MANY_CANDIDATES",
                    "匹配的候选物料超过 " + MAX_CANDIDATES + " 个，请使用更精确的型号或料号。");
        }
        if (matches.isEmpty()) {
            return Result.success(new QuoteCandidates(ORDER_QUOTE_VERSION, List.of(), Map.of(), Map.of()));
        }

        List<Long> partIds = matches.stream().map(Part::getId).toList();
        List<Long> supplierIds = matches.stream().map(Part::getSupplierId).filter(Objects::nonNull).distinct().toList();
        List<Supplier> suppliers = supplierIds.isEmpty() ? List.of() : supplierMapper.selectBatchIds(supplierIds);
        List<Inventory> inventories = inventoryMapper.selectList(new LambdaQueryWrapper<Inventory>()
                .select(Inventory::getPartId, Inventory::getCurrentQuantity, Inventory::getSafetyStock,
                        Inventory::getWarehouseLocation)
                .in(Inventory::getPartId, partIds));

        return Result.success(new QuoteCandidates(ORDER_QUOTE_VERSION,
                matches.stream().map(part -> new QuotePart(part.getId(), part.getPartCode(), part.getName(),
                        part.getModel(), part.getManufacturer(), part.getManufacturerPartNumber(),
                        part.getPackageType(), part.getTemperatureGrade(), part.getSpecification(), part.getUnit(),
                        part.getPurchasePrice(), part.getSupplierId(), part.getMinOrderQuantity(),
                        part.getLeadTimeDays(), part.getQuoteRevision())).toList(),
                suppliers.stream().collect(Collectors.toMap(Supplier::getId, supplier -> new QuoteSupplier(
                        supplier.getId(), supplier.getName(), supplier.getCreditRating(), supplier.getStatus(),
                        supplier.getQuoteRevision()))),
                inventories.stream().collect(Collectors.toMap(Inventory::getPartId, inventory -> new QuoteInventory(
                        inventory.getPartId(), inventory.getCurrentQuantity(), inventory.getSafetyStock(),
                        inventory.getWarehouseLocation())))));
    }

    private List<Part> findParts(String term) {
        // Keep the ERP search for discovery. Narrow an overfull page before applying the cap.
        List<Part> found = partService.pageParts(new Page<>(1, MAX_CANDIDATES + 1, false),
                term, null, null).getRecords();
        if (found.size() > MAX_CANDIDATES) {
            List<Part> exact = partService.lambdaQuery()
                    .and(w -> w.eq(Part::getPartCode, term).or().eq(Part::getManufacturerPartNumber, term)
                            .or().eq(Part::getModel, term).or().eq(Part::getName, term))
                    .orderByDesc(Part::getId)
                    .last("LIMIT " + (MAX_CANDIDATES + 1)).list();
            if (!exact.isEmpty()) return exact;
        }
        // A clarification can be answered with a code or a model plus its package.
        int split = term.lastIndexOf(' ');
        if (found.isEmpty() && split > 0) {
            String model = term.substring(0, split).strip();
            return partService.lambdaQuery()
                    .eq(Part::getPackageType, term.substring(split + 1))
                    .and(w -> w.eq(Part::getModel, model).or().eq(Part::getManufacturerPartNumber, model)
                            .or().eq(Part::getName, model))
                    .orderByDesc(Part::getId)
                    .last("LIMIT " + (MAX_CANDIDATES + 1)).list();
        }
        return found;
    }

    public record QuoteCandidates(int orderQuoteVersion, List<QuotePart> parts, Map<Long, QuoteSupplier> suppliers,
                                  Map<Long, QuoteInventory> inventories) {}

    public record QuotePart(Long id, String partCode, String name, String model, String manufacturer,
                            String manufacturerPartNumber, String packageType, String temperatureGrade,
                            String specification, String unit, BigDecimal purchasePrice,
                            Long supplierId, Integer minOrderQuantity, Integer leadTimeDays, Long quoteRevision) {}

    public record QuoteSupplier(Long id, String name, String creditRating, Integer status, Long quoteRevision) {}

    public record QuoteInventory(Long partId, Integer currentQuantity, Integer safetyStock, String warehouseLocation) {}
}
