package com.reconengine.recon.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.reconengine.recon.domain.Classification.Broken;
import com.reconengine.recon.domain.Classification.Matched;
import com.reconengine.recon.domain.Classification.Waiting;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** The full decision table, one row per combination that matters. */
class BreakClassifierTest {

    private static final LocalDate TXN_DATE = LocalDate.of(2026, 12, 1);
    private static final LocalDate SAME_DAY = TXN_DATE;
    private static final LocalDate NEXT_DAY = TXN_DATE.plusDays(1);
    private static final long AMOUNT = 50_000;

    private final BreakClassifier classifier = new BreakClassifier(1);

    static Stream<Arguments> decisionTable() {
        return Stream.of(
                // internal, npci, bank credits, run date, expected outcome
                row("SUCCESS", "SUCCESS", credits(AMOUNT), SAME_DAY, "MATCHED"),
                row("SUCCESS", "DEEMED", credits(AMOUNT), SAME_DAY, "MATCHED"),
                row("FAILED", "FAILED", credits(), SAME_DAY, "MATCHED_FAILED"),
                row("FAILED", null, credits(), NEXT_DAY, "MATCHED_FAILED"),
                row(null, "FAILED", credits(), SAME_DAY, "MATCHED_FAILED"),
                row("FAILED", "SUCCESS", credits(AMOUNT), SAME_DAY, "DEBITED_NOT_CONFIRMED"),
                row("FAILED", "FAILED", credits(AMOUNT), SAME_DAY, "UNEXPECTED_CREDIT"),
                row("PENDING", "FAILED", credits(AMOUNT), SAME_DAY, "UNEXPECTED_CREDIT"),
                row(null, "FAILED", credits(AMOUNT), SAME_DAY, "UNEXPECTED_CREDIT"),
                row("FAILED", null, credits(AMOUNT), NEXT_DAY, "UNEXPECTED_CREDIT"),
                row("SUCCESS", "SUCCESS", credits(AMOUNT, AMOUNT), SAME_DAY, "DUPLICATE_CREDIT"),
                row("PENDING", "SUCCESS", credits(AMOUNT), SAME_DAY, "LATE_SUCCESS"),
                row("PENDING", "FAILED", credits(), SAME_DAY, "LATE_FAILURE"),
                row("PENDING", null, credits(), NEXT_DAY, "STUCK_PENDING"),
                row("PENDING", null, credits(), SAME_DAY, "WAITING"),
                row("SUCCESS", "SUCCESS", credits(), SAME_DAY, "WAITING"),
                row("SUCCESS", "SUCCESS", credits(), NEXT_DAY, "MISSING_IN_BANK"),
                row("SUCCESS", null, credits(AMOUNT), SAME_DAY, "WAITING"),
                row("SUCCESS", null, credits(AMOUNT), NEXT_DAY, "MISSING_IN_NPCI"),
                row(null, "SUCCESS", credits(AMOUNT), SAME_DAY, "MISSING_IN_INTERNAL"),
                row(null, "SUCCESS", credits(), SAME_DAY, "WAITING"),
                row(null, "SUCCESS", credits(), NEXT_DAY, "MISSING_IN_INTERNAL"),
                row(null, null, credits(AMOUNT), NEXT_DAY, "UNIDENTIFIED_CREDIT"),
                row("SUCCESS", "SUCCESS", credits(AMOUNT - 100), SAME_DAY, "AMOUNT_MISMATCH"),
                row("SUCCESS", "FAILED", credits(), SAME_DAY, "FALSE_SUCCESS"),
                row("SUCCESS", "FAILED", credits(AMOUNT), SAME_DAY, "STATUS_MISMATCH"),
                row("PENDING", "SUCCESS", credits(AMOUNT, AMOUNT), SAME_DAY, "AMBIGUOUS"));
    }

    @ParameterizedTest(name = "internal={0} npci={1} bank={2} run={3} -> {4}")
    @MethodSource("decisionTable")
    void classifies(String internal, String npci, List<Long> bank, LocalDate runDate, String expected) {
        Classification result = classifier.classify(group(internal, npci, bank), runDate);

        assertThat(outcome(result)).isEqualTo(expected);
    }

    @Test
    void everyCreditedRupeeLandsInExactlyOneLedgerBucket() {
        for (Arguments row : decisionTable().toList()) {
            Object[] args = row.get();
            @SuppressWarnings("unchecked")
            List<Long> bank = (List<Long>) args[2];
            Classification result =
                    classifier.classify(group((String) args[0], (String) args[1], bank), (LocalDate) args[3]);
            long credited = bank.stream().mapToLong(Long::longValue).sum();
            long booked = switch (result) {
                case Matched m -> m.movement().totalPaise();
                case Broken b -> b.movement().totalPaise();
                case Waiting w -> credited;
            };
            assertThat(booked).as("row %s", java.util.Arrays.toString(args)).isEqualTo(credited);
        }
    }

    @Test
    void duplicateCreditSettlesTheFirstAndRefundsTheRest() {
        var result = (Broken) classifier.classify(group("SUCCESS", "SUCCESS", credits(AMOUNT, AMOUNT)), SAME_DAY);

        assertThat(result.movement()).isEqualTo(new MoneyMovement(AMOUNT, AMOUNT, 0));
        assertThat(result.amountAtStakePaise()).isEqualTo(AMOUNT);
        assertThat(result.type().action()).isEqualTo(ResolutionAction.AUTO_REFUND);
    }

    @Test
    void debitedButFailedIsRefundedWithinTPlusFive() {
        var result = (Broken) classifier.classify(group("FAILED", "SUCCESS", credits(AMOUNT)), SAME_DAY);

        assertThat(result.movement()).isEqualTo(MoneyMovement.refund(AMOUNT));
        assertThat(result.type().tatDays()).isEqualTo(5);
    }

    private static Arguments row(String internal, String npci, List<Long> bank, LocalDate runDate, String expected) {
        return Arguments.of(internal, npci, bank, runDate, expected);
    }

    private static List<Long> credits(long... amounts) {
        List<Long> list = new ArrayList<>();
        for (long amount : amounts) {
            list.add(amount);
        }
        return list;
    }

    private static GroupSnapshot group(String internal, String npci, List<Long> bank) {
        Instant at = Instant.parse("2026-12-01T10:00:00Z");
        List<Leg> credits = new ArrayList<>();
        for (int i = 0; i < bank.size(); i++) {
            credits.add(new Leg(100 + i, Source.BANK, bank.get(i), "CREDIT", "412345678901", "payer@ok", at));
        }
        return new GroupSnapshot(
                1,
                "txn-1",
                TXN_DATE,
                Optional.ofNullable(internal).map(s -> new Leg(1, Source.INTERNAL, AMOUNT, s, null, "payer@ok", at)),
                Optional.ofNullable(npci).map(s -> new Leg(2, Source.NPCI, AMOUNT, s, "412345678901", "payer@ok", at)),
                credits,
                MoneyMovement.NONE);
    }

    private static String outcome(Classification result) {
        return switch (result) {
            case Matched m -> m.outcome();
            case Waiting w -> "WAITING";
            case Broken b -> b.type().name();
        };
    }
}
