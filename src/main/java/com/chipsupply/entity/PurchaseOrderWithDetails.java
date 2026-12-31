package com.chipsupply.entity;

import com.chipsupply.dto.OrderQuote;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * 采购订单（包含订单明细及芯片物料详情）
 */
public class PurchaseOrderWithDetails extends PurchaseOrder {

    /**
     * 订单明细列表（包含芯片物料详情）
     */
    private List<OrderDetailWithPart> orderDetail;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    private OrderQuote quote;
    @JsonIgnore
    private boolean quoteRequired;
    @JsonIgnore
    private boolean revisionRequired;

    public OrderQuote getQuote() { return quote; }
    public void setQuote(OrderQuote quote) { this.quote = quote; }

    /** Set only by the authenticated account policy, never from the request body. */
    public void requireQuote() { quoteRequired = true; }
    public boolean isQuoteRequired() { return quoteRequired; }
    public void requireRevision() { revisionRequired = true; }
    public boolean isRevisionRequired() { return revisionRequired; }

    public List<OrderDetailWithPart> getOrderDetail() {
        return orderDetail;
    }

    public void setOrderDetail(List<OrderDetailWithPart> orderDetail) {
        this.orderDetail = orderDetail;
    }
}
