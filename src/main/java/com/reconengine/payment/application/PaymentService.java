package com.reconengine.payment.application;

import com.reconengine.ledger.application.LedgerService;
import com.reconengine.outbox.application.Outbox;
import com.reconengine.outbox.application.OutboxEvent;
import com.reconengine.payment.application.port.MerchantStore;
import com.reconengine.payment.application.port.PaymentStore;
import com.reconengine.payment.application.port.UpiSwitchGateway;
import com.reconengine.payment.domain.Merchant;
import com.reconengine.payment.domain.Payment;
import com.reconengine.payment.domain.PaymentAccounting;
import com.reconengine.payment.domain.PaymentStatus;
import com.reconengine.payment.domain.SwitchOutcome;
import com.reconengine.shared.domain.Backoff;
import com.reconengine.shared.domain.BusinessCalendar;
import com.reconengine.shared.domain.Money;
import com.reconengine.shared.domain.UuidV7;
import com.reconengine.shared.error.BusinessRuleException;
import com.reconengine.shared.error.NotFoundException;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Payment lifecycle. The switch call is made outside any database transaction: holding a transaction (and
 * a pooled connection, and row locks) across a network call that can take seconds is how connection pools
 * get exhausted under load.
 */
@Service
public class PaymentService {

    private static final Logger log = LoggerFactory.getLogger(PaymentService.class);

    private final PaymentStore payments;
    private final MerchantStore merchants;
    private final UpiSwitchGateway upiSwitch;
    private final LedgerService ledger;
    private final Outbox outbox;
    private final TransactionTemplate tx;
    private final PaymentProperties properties;
    private final Backoff statusCheckBackoff;
    private final Clock clock;

    public PaymentService(
            PaymentStore payments,
            MerchantStore merchants,
            UpiSwitchGateway upiSwitch,
            LedgerService ledger,
            Outbox outbox,
            TransactionTemplate tx,
            PaymentProperties properties,
            Clock clock) {
        this.payments = payments;
        this.merchants = merchants;
        this.upiSwitch = upiSwitch;
        this.ledger = ledger;
        this.outbox = outbox;
        this.tx = tx;
        this.properties = properties;
        this.statusCheckBackoff = new Backoff(properties.statusCheckBase(), properties.statusCheckMax());
        this.clock = clock;
    }

    public record InitiatePayment(String merchantId, String merchantOrderId, String payerVpa, Money amount) {}

    public Payment initiate(InitiatePayment command) {
        if (!command.amount().isPositive()) {
            throw new BusinessRuleException("amount must be positive");
        }
        merchants.find(command.merchantId()).orElseThrow(() -> new NotFoundException("Merchant", command.merchantId()));
        Optional<Payment> existing = payments.findByMerchantOrder(command.merchantId(), command.merchantOrderId());
        if (existing.isPresent()) {
            // The merchant order id is a natural idempotency key, independent of the HTTP Idempotency-Key.
            return existing.get();
        }

        Instant now = clock.instant();
        Payment payment = new Payment(
                UuidV7.next(clock),
                command.merchantId(),
                command.merchantOrderId(),
                command.payerVpa(),
                command.amount(),
                PaymentStatus.INITIATED,
                null,
                null,
                BusinessCalendar.businessDateOf(now),
                0,
                now,
                now);
        tx.executeWithoutResult(status -> payments.insert(payment, now.plus(properties.initiatedCheckDelay())));

        SwitchOutcome outcome;
        try {
            outcome = upiSwitch.collect(payment);
        } catch (RuntimeException e) {
            log.warn("Switch call for payment {} failed; leaving it for the status checker", payment.id(), e);
            outcome = new SwitchOutcome.Pending(
                    "switch call failed: " + e.getClass().getSimpleName());
        }
        SwitchOutcome finalOutcome = outcome;
        return tx.execute(status -> applyOutcome(payment.id(), finalOutcome).orElseGet(() -> get(payment.id())));
    }

    @Transactional(readOnly = true)
    public Payment get(UUID id) {
        return payments.find(id).orElseThrow(() -> new NotFoundException("Payment", id));
    }

    /** Applies a switch callback. Duplicate and out-of-order callbacks are harmless. */
    @Transactional
    public Payment handleCallback(UUID paymentId, SwitchOutcome outcome) {
        get(paymentId);
        return applyOutcome(paymentId, outcome).orElseGet(() -> get(paymentId));
    }

    /**
     * Applies a final status decided by reconciliation (a late success or failure that the live flow
     * missed). Runs inside the reconciliation transaction.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Payment> resolveFromReconciliation(UUID paymentId, SwitchOutcome outcome) {
        return applyOutcome(paymentId, outcome);
    }

    /**
     * Compare-and-set transition plus its side effects (ledger, outbox) in the caller's transaction.
     * Returns empty when the transition is not legal from the current state, which is how duplicate or
     * contradicting messages are ignored.
     */
    Optional<Payment> applyOutcome(UUID paymentId, SwitchOutcome outcome) {
        PaymentStatus target = outcome.targetStatus();
        String rrn = switch (outcome) {
            case SwitchOutcome.Succeeded s -> s.rrn();
            case SwitchOutcome.Failed f -> f.rrn();
            case SwitchOutcome.Pending p -> null;
        };
        String reason = outcome instanceof SwitchOutcome.Failed f ? f.reason() : null;
        Instant nextCheck =
                target == PaymentStatus.PENDING ? clock.instant().plus(statusCheckBackoff.delayBefore(1)) : null;

        Optional<Payment> updated =
                payments.transition(paymentId, target.legalPredecessors(), target, rrn, reason, nextCheck);
        updated.ifPresentOrElse(
                this::recordSideEffects,
                () -> log.debug("Ignored {} for payment {}: not legal from its current state", target, paymentId));
        return updated;
    }

    private void recordSideEffects(Payment payment) {
        if (payment.status() == PaymentStatus.SUCCESS) {
            Merchant merchant = merchants.find(payment.merchantId()).orElseThrow();
            ledger.post(PaymentAccounting.success(payment, merchant));
        }
        Map<String, Object> payload = new HashMap<>();
        payload.put("paymentId", payment.id().toString());
        payload.put("merchantId", payment.merchantId());
        payload.put("merchantOrderId", payment.merchantOrderId());
        payload.put("status", payment.status().name());
        payload.put("amountPaise", payment.amount().paise());
        if (payment.rrn() != null) {
            payload.put("rrn", payment.rrn());
        }
        outbox.append(new OutboxEvent("PAYMENT", payment.id().toString(), "PaymentStatusChanged", payload));
    }

    /** Polls the switch for payments without a final status. Returns how many payments were checked. */
    public int checkStuckPayments() {
        Instant now = clock.instant();
        var due = tx.execute(status -> payments.claimDueForStatusCheck(
                now, now.plus(properties.statusCheckLease()), properties.statusCheckBatchSize()));
        if (due == null) {
            return 0;
        }
        for (Payment payment : due) {
            SwitchOutcome outcome;
            try {
                outcome = upiSwitch.checkStatus(payment.id());
            } catch (RuntimeException e) {
                log.warn("Status check for payment {} failed", payment.id(), e);
                outcome = new SwitchOutcome.Pending("status check failed");
            }
            SwitchOutcome finalOutcome = outcome;
            tx.executeWithoutResult(status -> {
                if (finalOutcome instanceof SwitchOutcome.Pending) {
                    scheduleNextCheck(payment);
                } else {
                    applyOutcome(payment.id(), finalOutcome);
                }
            });
        }
        return due.size();
    }

    private void scheduleNextCheck(Payment payment) {
        if (payment.status() == PaymentStatus.INITIATED) {
            // The switch has never heard of it or never answered: from now on it is simply pending.
            applyOutcome(payment.id(), new SwitchOutcome.Pending("no answer from switch"));
            return;
        }
        // After the last attempt the payment stays PENDING and reconciliation settles it from the files.
        Instant next = payment.statusCheckAttempts() >= properties.statusCheckMaxAttempts()
                ? null
                : clock.instant().plus(statusCheckBackoff.delayBefore(payment.statusCheckAttempts() + 1));
        payments.scheduleStatusCheck(payment.id(), next);
    }
}
