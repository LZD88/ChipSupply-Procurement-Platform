package com.chipsupply.controller;

import com.chipsupply.common.Result;
import com.chipsupply.service.OutboxDeliveryService;
import com.chipsupply.service.ProcurementIssueService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController @RequestMapping("/api/control-tower") @RequiredArgsConstructor
public class ProcurementRecoveryController {
    private final ProcurementIssueService issues;
    private final OutboxDeliveryService delivery;
    public record Revision(@Min(0) long revision) {}
    @GetMapping("/issues")
    public Result<Map<String,Object>> list(@RequestParam String kind,@RequestParam(defaultValue="1") int page,@RequestParam(defaultValue="20") int size){return Result.success(issues.list(kind,page,size));}
    @GetMapping("/issues/{kind}/{orderId}")
    public Result<Map<String,Object>> detail(@PathVariable String kind,@PathVariable long orderId){return Result.success(issues.detail(kind,orderId));}
    @PutMapping("/issues/{kind}/{orderId}")
    public Result<Map<String,Object>> save(@PathVariable String kind,@PathVariable long orderId,@Valid @RequestBody ProcurementIssueService.Update body){return Result.success(issues.save(kind,orderId,body,ProcurementIssueService.actor()));}
    @PostMapping("/issues/{kind}/{orderId}/verify")
    public Result<Map<String,Object>> verify(@PathVariable String kind,@PathVariable long orderId,@Valid @RequestBody Revision body){return Result.success(issues.verify(kind,orderId,body.revision(),ProcurementIssueService.actor()));}
    @GetMapping("/outbox")
    public Result<Map<String,Object>> outbox(@RequestParam(defaultValue="1") int page,@RequestParam(defaultValue="20") int size,@RequestParam(required=false) String status){return Result.success(delivery.overview(page,size,status));}
    @PostMapping("/outbox/{id}/retry")
    public Result<Void> retry(@PathVariable long id,@Valid @RequestBody Revision body){delivery.retry(id,body.revision(),ProcurementIssueService.actor());return Result.success();}
}
