package com.chipsupply.controller;

import com.chipsupply.common.Result;
import com.chipsupply.service.ProcurementAnalyticsService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController @RequestMapping("/api/v2") @RequiredArgsConstructor
public class ProcurementAnalyticsController {
    private final ProcurementAnalyticsService analytics;
    @GetMapping("/intelligence/replenishment/{partId}")
    public Result<Map<String,Object>> replenishmentPart(@PathVariable Long partId) {
        return Result.success(analytics.replenishmentPart(partId));
    }
    @GetMapping("/intelligence/{kind}")
    public Result<Map<String,Object>> intelligence(@PathVariable String kind,@RequestParam(defaultValue="1") int page,
            @RequestParam(defaultValue="20") int size,@RequestParam(required=false) String q,@RequestParam(required=false) String level) {
        if(!java.util.Set.of("replenishment","supplier-risks","order-anomalies").contains(kind))
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.NOT_FOUND,"分析接口不存在");
        return Result.success(analytics.page(kind,page,size,q,level));
    }
    @GetMapping("/control-tower/todos")
    public Result<Map<String,Object>> todos(@RequestParam(defaultValue="approval") String kind,
            @RequestParam(defaultValue="1") int page, @RequestParam(defaultValue="20") int size,
            @RequestParam(defaultValue="true") boolean includeAllCounts) {
        return Result.success(analytics.todos(kind,page,size,includeAllCounts));
    }

    @GetMapping("/control-tower/reconciliation")
    public Result<Map<String,Object>> reconciliation(@RequestParam(defaultValue="1") int page,@RequestParam(defaultValue="20") int size,
            @RequestParam(required=false) String q,@RequestParam(required=false) String level) {
        return Result.success(analytics.page("reconciliation",page,size,q,level));
    }
}
