package com.reconengine.refund.adapter.web;

import com.reconengine.refund.application.RefundService;
import com.reconengine.refund.domain.Refund;
import com.reconengine.refund.domain.RefundStatus;
import com.reconengine.shared.web.Page;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.UUID;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Validated
@RequestMapping("/api/v1/refunds")
class RefundController {

    private final RefundService refunds;

    RefundController(RefundService refunds) {
        this.refunds = refunds;
    }

    @GetMapping
    Page<Refund> list(
            @RequestParam(required = false) RefundStatus status,
            @RequestParam(required = false) UUID cursor,
            @RequestParam(defaultValue = "50") @Min(1) @Max(500) int limit) {
        return refunds.list(status, cursor, limit);
    }

    @GetMapping("/{id}")
    Refund get(@PathVariable UUID id) {
        return refunds.get(id);
    }

    @PostMapping("/{id}/retry")
    Refund retry(@PathVariable UUID id) {
        return refunds.retryDead(id);
    }
}
