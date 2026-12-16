package com.reconengine.recon.application;

import com.reconengine.ledger.application.LedgerService;
import com.reconengine.recon.application.port.BreakStore;
import com.reconengine.recon.application.port.BreakStore.AuditRecord;
import com.reconengine.recon.domain.Break;
import com.reconengine.recon.domain.BreakStatus;
import com.reconengine.recon.domain.BreakType;
import com.reconengine.recon.domain.ManualAction;
import com.reconengine.recon.domain.ReconAccounting;
import com.reconengine.recon.domain.ResolutionProposal;
import com.reconengine.refund.application.RefundRequest;
import com.reconengine.refund.application.RefundService;
import com.reconengine.shared.domain.BusinessCalendar;
import com.reconengine.shared.domain.Money;
import com.reconengine.shared.error.BusinessRuleException;
import com.reconengine.shared.error.NotFoundException;
import com.reconengine.shared.security.CurrentActor;
import com.reconengine.shared.web.Page;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Break workflow. Automatic resolutions are applied by reconciliation; everything else goes through
 * maker-checker: an operator proposes, a different supervisor approves, and only then does money move.
 */
@Service
public class BreakService {

    private final BreakStore breaks;
    private final LedgerService ledger;
    private final RefundService refunds;
    private final Clock clock;

    public BreakService(BreakStore breaks, LedgerService ledger, RefundService refunds, Clock clock) {
        this.breaks = breaks;
        this.ledger = ledger;
        this.refunds = refunds;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public Page<Break> list(BreakStatus status, BreakType type, Long cursor, int limit) {
        List<Break> items = breaks.list(status, type, cursor == null ? 0 : cursor, limit + 1);
        boolean more = items.size() > limit;
        List<Break> page = more ? items.subList(0, limit) : items;
        return new Page<>(page, more ? String.valueOf(page.getLast().id()) : null);
    }

    @Transactional(readOnly = true)
    public Break get(long id) {
        return breaks.find(id).orElseThrow(() -> new NotFoundException("Break", id));
    }

    @Transactional(readOnly = true)
    public List<ResolutionProposal> proposals(long breakId) {
        get(breakId);
        return breaks.proposals(breakId);
    }

    @Transactional(readOnly = true)
    public List<AuditRecord> history(long breakId) {
        get(breakId);
        return breaks.history(breakId);
    }

    /** Maker step. */
    @Transactional
    public ResolutionProposal propose(long breakId, ManualAction action, String note) {
        Break brk = lock(breakId);
        if (brk.status() != BreakStatus.AWAITING_REVIEW) {
            throw new BusinessRuleException("Break " + breakId + " is " + brk.status() + ", not AWAITING_REVIEW");
        }
        action.checkApplicableTo(brk);
        Instant now = clock.instant();
        ResolutionProposal proposal = breaks.insertProposal(breakId, action, note, CurrentActor.get(), now);
        breaks.updateStatus(breakId, BreakStatus.PENDING_APPROVAL, null, null);
        return proposal;
    }

    /** Checker step: executes the proposed action. */
    @Transactional
    public Break approve(long breakId, long proposalId, String note) {
        Break brk = lock(breakId);
        ResolutionProposal proposal = pendingProposal(breakId, proposalId);
        String checker = CurrentActor.get();
        if (checker.equals(proposal.proposedBy())) {
            throw new BusinessRuleException("Four-eyes rule: the proposer cannot approve their own proposal");
        }
        Instant now = clock.instant();
        breaks.decide(proposalId, "APPROVED", checker, now, note);
        Money amount = Money.ofPaise(brk.amountPaise());
        switch (proposal.action()) {
            case REFUND -> {
                ledger.post(ReconAccounting.suspenseToRefund(breakId, amount));
                refunds.request(new RefundRequest(
                        breakId,
                        brk.txnRef(),
                        brk.rrn(),
                        brk.payerVpa(),
                        amount,
                        BusinessCalendar.businessDateOf(now).plusDays(1)));
                breaks.updateStatus(breakId, BreakStatus.AUTO_RESOLVING, null, "Refund approved: " + proposal.note());
            }
            case WRITE_OFF -> {
                ledger.post(ReconAccounting.writeOffReceivable(breakId, amount));
                breaks.updateStatus(breakId, BreakStatus.RESOLVED, now, "Written off: " + proposal.note());
            }
            case ACCEPT_AS_IS ->
                breaks.updateStatus(breakId, BreakStatus.RESOLVED, now, "Accepted: " + proposal.note());
        }
        return get(breakId);
    }

    @Transactional
    public Break reject(long breakId, long proposalId, String note) {
        lock(breakId);
        ResolutionProposal proposal = pendingProposal(breakId, proposalId);
        String checker = CurrentActor.get();
        if (checker.equals(proposal.proposedBy())) {
            throw new BusinessRuleException("Four-eyes rule: the proposer cannot reject their own proposal");
        }
        breaks.decide(proposalId, "REJECTED", checker, clock.instant(), note);
        breaks.updateStatus(breakId, BreakStatus.AWAITING_REVIEW, null, null);
        return get(breakId);
    }

    private Break lock(long breakId) {
        return breaks.lock(breakId).orElseThrow(() -> new NotFoundException("Break", breakId));
    }

    private ResolutionProposal pendingProposal(long breakId, long proposalId) {
        return breaks.findPendingProposal(breakId, proposalId)
                .orElseThrow(() -> new NotFoundException("Pending proposal", proposalId));
    }
}
