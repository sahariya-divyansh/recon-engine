package com.reconengine.recon.domain;

import com.reconengine.recon.domain.Classification.Broken;
import com.reconengine.recon.domain.Classification.Matched;
import com.reconengine.recon.domain.Classification.Waiting;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;

/**
 * The reconciliation decision table. Pure and deterministic: same snapshot and run date, same answer, so it
 * can be tested exhaustively without a database and re-run safely after a crash.
 *
 * <p>Precedence: missing sources first (with a settlement window for files that arrive late), then amount
 * disagreements, then status disagreements.
 */
public final class BreakClassifier {

    private final int settlementWindowDays;

    public BreakClassifier(int settlementWindowDays) {
        if (settlementWindowDays < 0) {
            throw new IllegalArgumentException("settlement window must not be negative");
        }
        this.settlementWindowDays = settlementWindowDays;
    }

    public Classification classify(GroupSnapshot group, LocalDate runDate) {
        boolean windowPassed = ChronoUnit.DAYS.between(group.businessDate(), runDate) >= settlementWindowDays;
        List<Leg> bank = group.bankCredits();
        long bankTotal = group.bankTotalPaise();

        if (group.internal().isEmpty() && group.npci().isEmpty()) {
            return broken(BreakType.UNIDENTIFIED_CREDIT, bankTotal, MoneyMovement.suspense(bankTotal));
        }
        if (group.npci().isEmpty()) {
            return windowPassed
                    ? withoutNpci(group.internal().orElseThrow(), bank, bankTotal)
                    : new Waiting("awaiting NPCI report");
        }

        Leg npci = group.npci().get();
        if (group.internal().isEmpty()) {
            if (!npci.isSuccess()) {
                return bank.isEmpty()
                        ? new Matched("MATCHED_FAILED", MoneyMovement.NONE)
                        : broken(BreakType.UNEXPECTED_CREDIT, bankTotal, MoneyMovement.refund(bankTotal));
            }
            if (bank.isEmpty() && !windowPassed) {
                return new Waiting("awaiting bank credit");
            }
            return broken(BreakType.MISSING_IN_INTERNAL, npci.amountPaise(), MoneyMovement.suspense(bankTotal));
        }

        Leg internal = group.internal().get();
        if (internal.amountPaise() != npci.amountPaise()) {
            return broken(
                    BreakType.AMOUNT_MISMATCH,
                    Math.abs(internal.amountPaise() - npci.amountPaise()),
                    MoneyMovement.suspense(bankTotal));
        }
        if (!npci.isSuccess()) {
            return npciFailed(internal, bank, bankTotal);
        }
        if (bank.isEmpty()) {
            return windowPassed
                    ? broken(BreakType.MISSING_IN_BANK, npci.amountPaise(), MoneyMovement.NONE)
                    : new Waiting("awaiting bank credit");
        }
        if (bank.stream().anyMatch(credit -> credit.amountPaise() != npci.amountPaise())) {
            return broken(BreakType.AMOUNT_MISMATCH, bankTotal, MoneyMovement.suspense(bankTotal));
        }
        return npciSucceeded(internal, bank, bankTotal);
    }

    private Classification withoutNpci(Leg internal, List<Leg> bank, long bankTotal) {
        if (internal.isSuccess()) {
            boolean moneyArrivedAsExpected = bank.size() == 1 && bankTotal == internal.amountPaise();
            return broken(
                    BreakType.MISSING_IN_NPCI,
                    internal.amountPaise(),
                    moneyArrivedAsExpected ? MoneyMovement.settle(bankTotal) : MoneyMovement.suspense(bankTotal));
        }
        if (internal.isFailed()) {
            return bank.isEmpty()
                    ? new Matched("MATCHED_FAILED", MoneyMovement.NONE)
                    : broken(BreakType.UNEXPECTED_CREDIT, bankTotal, MoneyMovement.refund(bankTotal));
        }
        return bank.isEmpty()
                ? broken(BreakType.STUCK_PENDING, internal.amountPaise(), MoneyMovement.NONE)
                : broken(BreakType.AMBIGUOUS, bankTotal, MoneyMovement.suspense(bankTotal));
    }

    private Classification npciFailed(Leg internal, List<Leg> bank, long bankTotal) {
        if (internal.isSuccess()) {
            return bank.isEmpty()
                    ? broken(BreakType.FALSE_SUCCESS, internal.amountPaise(), MoneyMovement.NONE)
                    : broken(BreakType.STATUS_MISMATCH, bankTotal, MoneyMovement.suspense(bankTotal));
        }
        if (!bank.isEmpty()) {
            return broken(BreakType.UNEXPECTED_CREDIT, bankTotal, MoneyMovement.refund(bankTotal));
        }
        return internal.isFailed()
                ? new Matched("MATCHED_FAILED", MoneyMovement.NONE)
                : broken(BreakType.LATE_FAILURE, internal.amountPaise(), MoneyMovement.NONE);
    }

    private Classification npciSucceeded(Leg internal, List<Leg> bank, long bankTotal) {
        long first = bank.getFirst().amountPaise();
        if (internal.isFailed()) {
            return broken(BreakType.DEBITED_NOT_CONFIRMED, bankTotal, MoneyMovement.refund(bankTotal));
        }
        if (bank.size() > 1) {
            return internal.isSuccess()
                    ? broken(
                            BreakType.DUPLICATE_CREDIT,
                            bankTotal - first,
                            new MoneyMovement(first, bankTotal - first, 0))
                    : broken(BreakType.AMBIGUOUS, bankTotal, MoneyMovement.suspense(bankTotal));
        }
        return internal.isSuccess()
                ? new Matched("MATCHED", MoneyMovement.settle(first))
                : broken(BreakType.LATE_SUCCESS, first, MoneyMovement.settle(first));
    }

    private static Broken broken(BreakType type, long amountAtStake, MoneyMovement movement) {
        return new Broken(type, amountAtStake, movement);
    }
}
