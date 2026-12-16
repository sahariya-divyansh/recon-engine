package com.reconengine.payment.adapter.web;

import com.reconengine.payment.application.PaymentService;
import com.reconengine.payment.application.PaymentService.InitiatePayment;
import com.reconengine.payment.domain.Payment;
import com.reconengine.shared.domain.Hashing;
import com.reconengine.shared.domain.Money;
import com.reconengine.shared.idempotency.IdempotencyService;
import com.reconengine.shared.idempotency.StoredResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.security.Principal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

@RestController
@RequestMapping("/api/v1/payments")
class PaymentController {

    private final PaymentService payments;
    private final IdempotencyService idempotency;
    private final JsonMapper json;

    PaymentController(PaymentService payments, IdempotencyService idempotency, JsonMapper json) {
        this.payments = payments;
        this.idempotency = idempotency;
        this.json = json;
    }

    record CreatePaymentRequest(
            @NotBlank @Size(max = 32) String merchantId,
            @NotBlank @Size(max = 64) String merchantOrderId,

            @NotBlank @Pattern(regexp = "^[a-zA-Z0-9.\\-_]{2,64}@[a-zA-Z]{2,64}$")
            String payerVpa,

            @Positive long amountPaise) {}

    record PaymentResponse(
            UUID id,
            String merchantId,
            String merchantOrderId,
            String payerVpa,
            long amountPaise,
            String status,
            String rrn,
            String failureReason,
            LocalDate businessDate,
            Instant createdAt) {

        static PaymentResponse from(Payment p) {
            return new PaymentResponse(
                    p.id(),
                    p.merchantId(),
                    p.merchantOrderId(),
                    p.payerVpa(),
                    p.amount().paise(),
                    p.status().name(),
                    p.rrn(),
                    p.failureReason(),
                    p.businessDate(),
                    p.createdAt());
        }
    }

    /** Creating a payment moves money, so the Idempotency-Key header is mandatory. */
    @PostMapping
    ResponseEntity<String> create(
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody CreatePaymentRequest request,
            Principal principal) {
        String requestHash = Hashing.sha256Hex(json.writeValueAsString(request));
        StoredResponse response =
                idempotency.execute("payments:" + principal.getName(), idempotencyKey, requestHash, () -> {
                    Payment payment = payments.initiate(new InitiatePayment(
                            request.merchantId(),
                            request.merchantOrderId(),
                            request.payerVpa(),
                            Money.ofPaise(request.amountPaise())));
                    return StoredResponse.of(
                            HttpStatus.CREATED.value(), json.writeValueAsString(PaymentResponse.from(payment)));
                });
        return ResponseEntity.status(response.status())
                .contentType(MediaType.APPLICATION_JSON)
                .header("Idempotent-Replayed", String.valueOf(response.replayed()))
                .body(response.body());
    }

    @GetMapping("/{id}")
    PaymentResponse get(@PathVariable UUID id) {
        return PaymentResponse.from(payments.get(id));
    }
}
