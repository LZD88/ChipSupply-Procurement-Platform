package com.chipsupply.common.exception;

public class LegacyAnalyticsLimitException extends RuntimeException {
    private final String kind;
    private final int limit;
    private final long total;
    public LegacyAnalyticsLimitException(String kind,int limit,long total) {
        super("旧分析接口结果超过兼容上限，请使用 v2 分页接口；未返回截断数据。");
        this.kind=kind;this.limit=limit;this.total=total;
    }
    public String getSuccessor(){return com.chipsupply.service.ProcurementAnalyticsService.successor(kind);}
    public int getLimit(){return limit;}
    public long getTotal(){return total;}
}
