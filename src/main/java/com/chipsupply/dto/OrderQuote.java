package com.chipsupply.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;

/** The approved comparison line, supplied by the assistant from stored decision evidence. */
public record OrderQuote(Long partId, String partCode, String partName, String model,
                         String manufacturer, String manufacturerPartNumber, String packageType,
                         String temperatureGrade, String specification, String unit,
                         Long supplierId, String supplierName, String creditRating,
                         Integer minOrderQuantity, Integer leadTimeDays,
                         Integer quantity, BigDecimal unitPrice, Long expiresAtEpochMs,
                         @JsonInclude(JsonInclude.Include.NON_NULL) Long partQuoteRevision,
                         @JsonInclude(JsonInclude.Include.NON_NULL) Long supplierQuoteRevision,
                         @JsonInclude(JsonInclude.Include.NON_NULL) String decisionId,
                         @JsonInclude(JsonInclude.Include.NON_NULL) BigDecimal budget,
                         @JsonInclude(JsonInclude.Include.NON_NULL) String originalDecisionId) {}
