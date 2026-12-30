package com.chipsupply.dto;

import java.math.BigDecimal;

/** The approved comparison line, supplied by the assistant from stored decision evidence. */
public record OrderQuote(Long partId, String partCode, String partName, String model,
                         String manufacturer, String manufacturerPartNumber, String packageType,
                         String temperatureGrade, String specification, String unit,
                         Long supplierId, String supplierName, String creditRating,
                         Integer minOrderQuantity, Integer leadTimeDays,
                         Integer quantity, BigDecimal unitPrice, Long expiresAtEpochMs) {}
