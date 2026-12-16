package com.reconengine.refund.application;

import com.reconengine.ledger.application.LedgerService;
import com.reconengine.outbox.application.Outbox;
import com.reconengine.outbox.application.OutboxEvent;
import com.reconengine.refund.application.port.RefundGateway;
import com.reconengine.refund.application.port.RefundOutcomeListener;
import com.reconengine.refund.application.port.RefundStore;
import com.reconengine.refund.application.port.RefundStore.Claim;
import com.reconengine.refund.domain.BankResult;
import com.reconengine.refund.domain.Refund;
import com.reconengine.refund.domain.RefundAccounting;
import com.reconengine.refund.domain.RefundPolicy;
import com.reconengine.refund.domain.RefundPolicy.Decision;
import com.reconengine.refund.domain.RefundStatus;
import com.reconengine.shared.domain.Backoff;
import com.reconengine.shared.domain.FaultInjector;
import com.reconengine.shared.domain.UuidV7;
import com.reconengine.shared.error.BusinessRuleException;
import com.reconengine.shared.error.NotFoundException;
import com.reconengine.shared.web.Page;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Executes refunds so that each one is paid exactly once, across retries, timeouts, crashes and concurrent
 * workers:
 *
 * <ol>
 *   <li>One refund per break ({@code UNIQUE (break_id)}), so a problem can never be refunded twice.
 *   <li>A stable refund reference on every attempt, so a bank that deduplicates sees the same refund.
 *   <li>After any ambiguous outcome (timeout, crash, expired lease) the next attempt asks the bank for the
 *       status before resubmitting; it never resubmits blindly.
 *   <li>Workers claim with {@code FOR UPDATE SKIP LOCKED} and hold a lease longer than the bank timeout;
 *       every write is fenced by the lease token, so a slow worker that lost its lease cannot overwrite.
 *   <li>The bank is called outside any database transaction.
 * </ol>
 */
@Service
public class RefundService {

    private static final Logger log = LoggerFactory.getLogger(RefundService.class);

    private final RefundStore store;
    private final RefundGateway bank;
    private final LedgerService ledger;
    private final Outbox outbox;
    private final List<RefundOutcomeListener> listeners;
    private final TransactionTemplate tx;
    private final RefundProperties properties;
    private final RefundPolicy policy;
    private final FaultInjector faults;
    private final MeterRegistry meters;
    private final Clock clock;

    public RefundService(
            RefundStore store,
            RefundGateway bank,
            LedgerService ledger,
            Outbox outbox,
            List<RefundOutcomeListener> listeners,
            TransactionTemplate tx,
            RefundProperties properties,
            FaultInjector faults,
            MeterRegistry meters,
            Clock clock) {
        this.store = store;
        this.bank = bank;
        this.ledger = ledger;
        this.outbox = outbox;
        this.listeners = listeners;
        this.tx = tx;
        this.properties = properties;
        this.policy = new RefundPolicy(
                properties.maxAttempts(), new Backoff(properties.backoffBase(), properties.backoffMax()));
        this.faults = faults;
        this.meters = meters;
        this.clock = clock;
    }

    /** Queues a refund in the caller's transaction. Requesting the same break again returns the existing one. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Refund request(RefundRequest request) {
        Instant now = clock.instant();
        Refund refund = new Refund(
                UuidV7.next(clock),
                Refund.refundRefFor(request.breakId()),
                request.breakId(),
                request.txnRef(),
                request.originalRrn(),
                request.payerVpa(),
                request.amount(),
                RefundStatus.PENDING,
                0,
                now,
                null,
                null,
                request.tatDeadline(),
                now,
                null);
        return store.insertIfAbsent(refund);
    }

    @Transactional(readOnly = true)
    public Refund get(UUID id) {
        return store.find(id).orElseThrow(() -> new NotFoundException("Refund", id));
    }

    @Transactional(readOnly = true)
    public Page<Refund> list(RefundStatus status, UUID after, int limit) {
        List<Refund> items = store.list(status, after, limit + 1);
        boolean more = items.size() > limit;
        List<Refund> page = more ? items.subList(0, limit) : items;
        return new Page<>(page, more ? page.getLast().id().toString() : null);
    }

    /** Puts a DEAD refund back in the queue. It starts with a status check, never a blind resubmit. */
    @Transactional
    public Refund retryDead(UUID id) {
        Refund refund = get(id);
        if (refund.status() != RefundStatus.DEAD) {
            throw new BusinessRuleException("Only DEAD refunds can be retried; this one is " + refund.status());
        }
        store.revive(id, clock.instant());
        return get(id);
    }

    /** Claims and processes one batch of due refunds. Returns how many were processed. */
    public int processDue() {
        Instant now = clock.instant();
        List<Claim> claims =
                tx.execute(status -> store.claimDue(now, now.plus(properties.lease()), properties.batchSize()));
        if (claims == null) {
            return 0;
        }
        for (Claim claim : claims) {
            try {
                process(claim);
            } catch (RuntimeException e) {
                // The refund stays IN_FLIGHT; when the lease expires the next worker checks its status first.
                log.error("Refund {} crashed mid-processing", claim.refund().id(), e);
            }
        }
        return claims.size();
    }

    private void process(Claim claim) {
        Refund refund = claim.refund();
        faults.at("refund.before-bank-call");
        BankResult result = callBank(claim);
        faults.at("refund.after-bank-call");
        Decision decision = policy.decide(result, refund.attempts(), clock.instant());
        tx.executeWithoutResult(status -> record(claim, decision));
    }

    private BankResult callBank(Claim claim) {
        Refund refund = claim.refund();
        if (claim.previousStatus().requiresStatusCheck()) {
            BankResult status = bank.status(refund.refundRef());
            if (!(status instanceof BankResult.NotFound)) {
                return status instanceof BankResult.Rejected rejected
                        ? new BankResult.Rejected(rejected.reason(), true)
                        : status;
            }
            log.info("Refund {} unknown to the bank after an ambiguous attempt; submitting", refund.refundRef());
        }
        return bank.submit(refund);
    }

    private void record(Claim claim, Decision decision) {
        Instant now = clock.instant();
        var updated = store.release(
                claim.refund().id(),
                claim.leaseToken(),
                decision.status(),
                decision.nextAttemptAt(),
                decision.bankRefundId(),
                decision.error(),
                decision.status() == RefundStatus.SUCCEEDED ? now : null);
        if (updated.isEmpty()) {
            log.warn(
                    "Lost the lease on refund {}; the new owner will reconcile it",
                    claim.refund().id());
            return;
        }
        Refund refund = updated.get();
        meters.counter("refunds.attempts", "result", decision.status().name()).increment();
        switch (refund.status()) {
            case SUCCEEDED -> {
                ledger.post(RefundAccounting.executed(refund));
                listeners.forEach(listener -> listener.onRefundExecuted(refund));
                outbox.append(event(refund, "RefundExecuted"));
                meters.timer("refunds.time_to_execute").record(Duration.between(refund.createdAt(), now));
            }
            case DEAD -> {
                listeners.forEach(listener -> listener.onRefundDead(refund));
                outbox.append(event(refund, "RefundDead"));
            }
            default -> {}
        }
    }

    private static OutboxEvent event(Refund refund, String type) {
        return new OutboxEvent(
                "REFUND",
                refund.id().toString(),
                type,
                Map.of(
                        "refundId", refund.id().toString(),
                        "refundRef", refund.refundRef(),
                        "breakId", refund.breakId(),
                        "amountPaise", refund.amount().paise(),
                        "attempts", refund.attempts()));
    }
}
