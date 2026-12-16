package com.reconengine.recon.application;

import com.reconengine.ledger.application.LedgerService;
import com.reconengine.ledger.domain.JournalEntry;
import com.reconengine.outbox.application.Outbox;
import com.reconengine.outbox.application.OutboxEvent;
import com.reconengine.payment.application.PaymentService;
import com.reconengine.payment.domain.SwitchOutcome;
import com.reconengine.recon.application.port.BreakStore;
import com.reconengine.recon.application.port.ReconStore;
import com.reconengine.recon.application.port.ReconStore.GroupUpdate;
import com.reconengine.recon.domain.Break;
import com.reconengine.recon.domain.BreakClassifier;
import com.reconengine.recon.domain.BreakStatus;
import com.reconengine.recon.domain.Classification;
import com.reconengine.recon.domain.Classification.Broken;
import com.reconengine.recon.domain.Classification.Matched;
import com.reconengine.recon.domain.Classification.Waiting;
import com.reconengine.recon.domain.GroupSnapshot;
import com.reconengine.recon.domain.Leg;
import com.reconengine.recon.domain.ReconAccounting;
import com.reconengine.recon.domain.ResolutionAction;
import com.reconengine.refund.application.RefundRequest;
import com.reconengine.refund.application.RefundService;
import com.reconengine.shared.domain.Money;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Classifies a batch of groups and applies every consequence in the caller's transaction: group status,
 * ledger postings, breaks, automatic resolutions and events. Either the whole batch commits or none of it.
 */
@Component
class ClassificationApplier {

    private final ReconStore recon;
    private final BreakStore breaks;
    private final LedgerService ledger;
    private final PaymentService payments;
    private final RefundService refunds;
    private final Outbox outbox;
    private final BreakClassifier classifier;
    private final MeterRegistry meters;
    private final Clock clock;

    ClassificationApplier(
            ReconStore recon,
            BreakStore breaks,
            LedgerService ledger,
            PaymentService payments,
            RefundService refunds,
            Outbox outbox,
            MatchingProperties properties,
            MeterRegistry meters,
            Clock clock) {
        this.recon = recon;
        this.breaks = breaks;
        this.ledger = ledger;
        this.payments = payments;
        this.refunds = refunds;
        this.outbox = outbox;
        this.classifier = new BreakClassifier(properties.settlementWindowDays());
        this.meters = meters;
        this.clock = clock;
    }

    record BatchResult(int matched, int broken, int waiting) {}

    @Transactional(propagation = Propagation.MANDATORY)
    BatchResult apply(LocalDate runDate, List<GroupSnapshot> groups) {
        Instant now = clock.instant();
        List<GroupUpdate> updates = new ArrayList<>();
        List<JournalEntry> entries = new ArrayList<>();
        List<Break> newBreaks = new ArrayList<>();
        Map<Long, GroupSnapshot> brokenGroups = new HashMap<>();
        int matched = 0;
        int waiting = 0;

        for (GroupSnapshot group : groups) {
            Classification result = classifier.classify(group, runDate);
            meters.counter("recon.groups.classified", "outcome", outcomeTag(result))
                    .increment();
            switch (result) {
                case Matched m -> {
                    matched++;
                    updates.add(new GroupUpdate(group.groupId(), "MATCHED", m.outcome(), m.movement()));
                    ReconAccounting.bankCredits(group.groupId(), m.movement(), group.alreadyBooked())
                            .ifPresent(entries::add);
                }
                case Waiting w -> waiting++;
                case Broken b -> {
                    updates.add(
                            new GroupUpdate(group.groupId(), "BREAK", b.type().name(), b.movement()));
                    ReconAccounting.bankCredits(group.groupId(), b.movement(), group.alreadyBooked())
                            .ifPresent(entries::add);
                    newBreaks.add(newBreak(group, b, now));
                    brokenGroups.put(group.groupId(), group);
                }
            }
        }

        ledger.post(entries);
        Map<Long, Long> breakIds = breaks.insert(newBreaks);
        List<OutboxEvent> events = new ArrayList<>();
        for (Break brk : newBreaks) {
            long breakId = breakIds.get(brk.groupId());
            resolveAutomatically(breakId, brk, brokenGroups.get(brk.groupId()));
            events.add(new OutboxEvent(
                    "BREAK",
                    String.valueOf(breakId),
                    "BreakDetected",
                    Map.of(
                            "breakId", breakId,
                            "type", brk.type().name(),
                            "severity", brk.severity().name(),
                            "action", brk.resolutionAction().name(),
                            "amountPaise", brk.amountPaise(),
                            "txnRef", brk.txnRef())));
        }
        recon.updateGroups(updates);
        outbox.appendAll(events);
        return new BatchResult(matched, newBreaks.size(), waiting);
    }

    private Break newBreak(GroupSnapshot group, Broken broken, Instant now) {
        ResolutionAction action = broken.type().action();
        BreakStatus status = switch (action) {
            case AUTO_REFUND -> BreakStatus.AUTO_RESOLVING;
            case AUTO_CONFIRM_PAYMENT, AUTO_FAIL_PAYMENT -> BreakStatus.RESOLVED;
            case MANUAL_REVIEW -> BreakStatus.AWAITING_REVIEW;
        };
        Integer tatDays = broken.type().tatDays();
        return new Break(
                0,
                group.groupId(),
                broken.type(),
                broken.type().severity(),
                status,
                action,
                broken.amountAtStakePaise(),
                broken.movement().fundsLocation(),
                group.txnRef(),
                group.rrn(),
                group.payerVpa(),
                group.businessDate(),
                now,
                tatDays == null ? null : group.businessDate().plusDays(tatDays),
                status == BreakStatus.RESOLVED ? now : null,
                status == BreakStatus.RESOLVED ? "Resolved automatically by reconciliation" : null);
    }

    private void resolveAutomatically(long breakId, Break brk, GroupSnapshot group) {
        boolean internalPending = group.internal().map(Leg::isPending).orElse(false);
        switch (brk.resolutionAction()) {
            case AUTO_REFUND -> {
                refunds.request(new RefundRequest(
                        breakId,
                        brk.txnRef(),
                        brk.rrn(),
                        brk.payerVpa(),
                        Money.ofPaise(brk.amountPaise()),
                        brk.tatDeadline()));
                if (internalPending) {
                    payments.resolveFromReconciliation(
                            UUID.fromString(brk.txnRef()),
                            new SwitchOutcome.Failed(brk.rrn(), "reconciliation: credit refunded"));
                }
            }
            case AUTO_CONFIRM_PAYMENT ->
                payments.resolveFromReconciliation(
                        UUID.fromString(brk.txnRef()), new SwitchOutcome.Succeeded(brk.rrn()));
            case AUTO_FAIL_PAYMENT ->
                payments.resolveFromReconciliation(
                        UUID.fromString(brk.txnRef()),
                        new SwitchOutcome.Failed(
                                brk.rrn(), "reconciliation: " + brk.type().name()));
            case MANUAL_REVIEW -> {}
        }
    }

    private static String outcomeTag(Classification result) {
        return switch (result) {
            case Matched m -> m.outcome();
            case Waiting w -> "WAITING";
            case Broken b -> b.type().name();
        };
    }
}
