package com.reconengine.payment.adapter.web;

import com.reconengine.payment.application.PaymentService;
import com.reconengine.payment.domain.SwitchOutcome;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Asynchronous result notifications from the UPI switch. Always 200 so the switch stops retrying. */
@RestController
@RequestMapping("/api/v1/switch/callbacks")
class SwitchCallbackController {

    private final PaymentService payments;

    SwitchCallbackController(PaymentService payments) {
        this.payments = payments;
    }

    enum CallbackStatus {
        SUCCESS,
        FAILED
    }

    record SwitchCallback(
            @NotNull UUID paymentId,
            @Pattern(regexp = "^[0-9]{12}$") String rrn,
            @NotNull CallbackStatus status,
            String reason) {}

    @PostMapping
    ResponseEntity<PaymentController.PaymentResponse> callback(@Valid @RequestBody SwitchCallback callback) {
        SwitchOutcome outcome = switch (callback.status()) {
            case SUCCESS -> new SwitchOutcome.Succeeded(callback.rrn());
            case FAILED -> new SwitchOutcome.Failed(callback.rrn(), callback.reason());
        };
        return ResponseEntity.ok(
                PaymentController.PaymentResponse.from(payments.handleCallback(callback.paymentId(), outcome)));
    }
}
