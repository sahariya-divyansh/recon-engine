package com.reconengine.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.reconengine.ledger.application.LedgerService;
import com.reconengine.recon.application.ReconRunService;
import com.reconengine.refund.application.RefundService;
import com.reconengine.reporting.application.ReportQueries;
import com.reconengine.simulator.scenario.GeneratedDay;
import com.reconengine.simulator.scenario.ScenarioGenerator;
import com.reconengine.support.IntegrationTest;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * End to end against ground truth: a generated day with every kind of discrepancy, reconciled, then every
 * transaction's outcome compared with what the generator says it must be.
 */
class ReconciliationIT extends IntegrationTest {

    static final LocalDate DAY = LocalDate.of(2026, 11, 2);

    @Autowired
    ScenarioGenerator generator;

    @Autowired
    ReconRunService recon;

    @Autowired
    RefundService refunds;

    @Autowired
    LedgerService ledger;

    @Autowired
    ReportQueries reports;

    @Test
    void reachesTheGroundTruthForEveryTransactionAndKeepsTheBooksBalanced() throws Exception {
        GeneratedDay day = generator.generate(DAY, 20_000, 42L);

        recon.run(DAY);
        recon.run(DAY.plusDays(1)); // settlement window has passed: late files are now really missing

        assertOutcomesMatch(day);
        assertThat(count("SELECT count(*) FROM recon_groups WHERE outcome = 'UNIDENTIFIED_CREDIT'"))
                .isEqualTo(day.expectedUnidentifiedCredits());
        assertThat(count("SELECT count(*) FROM recon_groups WHERE status = 'OPEN'"))
                .isZero();
        assertThat(count("SELECT count(*) FROM recon_entries WHERE group_id IS NULL"))
                .isZero();

        drainRefunds();
        assertThat(count("SELECT count(*) FROM refunds WHERE status <> 'SUCCEEDED'"))
                .isZero();
        assertThat(count("SELECT count(*) FROM breaks WHERE status = 'AUTO_RESOLVING'"))
                .isZero();
        assertThat(ledger.trialBalance().balanced()).isTrue();
        assertThat(balance("CUSTOMER_REFUND_PAYABLE")).isZero();
        assertThat(reports.nodalProof().differencePaise()).isZero();
        assertThat(count("SELECT count(*) FROM payments WHERE status IN ('INITIATED', 'PENDING')"))
                .isZero();
    }

    @Test
    void rerunningAReconciledDayChangesNothing() {
        generator.generate(DAY, 3_000, 7L);
        recon.run(DAY);
        recon.run(DAY.plusDays(1));
        long breaks = count("SELECT count(*) FROM breaks");
        long entries = count("SELECT count(*) FROM journal_entries");
        long refundsQueued = count("SELECT count(*) FROM refunds");

        recon.run(DAY.plusDays(1));
        recon.run(DAY);

        assertThat(count("SELECT count(*) FROM breaks")).isEqualTo(breaks);
        assertThat(count("SELECT count(*) FROM journal_entries")).isEqualTo(entries);
        assertThat(count("SELECT count(*) FROM refunds")).isEqualTo(refundsQueued);
    }

    @Test
    void aLateDuplicateCreditReopensAMatchedTransaction() throws Exception {
        generator.generate(DAY, 500, 11L);
        recon.run(DAY.plusDays(1));
        String rrn = jdbc.queryForObject(
                "SELECT rrn FROM recon_groups WHERE outcome = 'MATCHED' ORDER BY id LIMIT 1", String.class);
        long amount = count(
                "SELECT amount_paise FROM recon_entries e JOIN recon_groups g ON g.id = e.group_id "
                        + "WHERE g.rrn = ? AND e.source = 'BANK'",
                rrn);

        // The bank credits the same transaction again in the next day's statement.
        String file =
                "txn_time,narration,utr,type,amount\n2026-11-03T09:00:00+05:30,UPI/CR/%s/LATE/late@okaxis,%s,CR,%s\n"
                        .formatted(
                                rrn,
                                rrn,
                                java.math.BigDecimal.valueOf(amount, 2).toPlainString());
        ingestion.ingest(
                com.reconengine.ingestion.domain.StatementSource.BANK,
                "late.csv",
                DAY.plusDays(1),
                new java.io.ByteArrayInputStream(file.getBytes()));
        recon.run(DAY.plusDays(2));

        assertThat(jdbc.queryForObject("SELECT outcome FROM recon_groups WHERE rrn = ?", String.class, rrn))
                .isEqualTo("DUPLICATE_CREDIT");
        drainRefunds();
        assertThat(balance("CUSTOMER_REFUND_PAYABLE")).isZero();
        assertThat(reports.nodalProof().differencePaise()).isZero();
    }

    @Autowired
    com.reconengine.ingestion.application.IngestionService ingestion;

    private void assertOutcomesMatch(GeneratedDay day) {
        Map<String, String> actual = new HashMap<>();
        jdbc.query(
                "SELECT txn_ref, outcome FROM recon_groups WHERE txn_ref NOT LIKE 'BANK-LINE:%'",
                rs -> {
                    actual.put(rs.getString(1), rs.getString(2));
                });
        Map<String, Integer> mismatches = new TreeMap<>();
        day.expectedOutcomes().forEach((txnRef, expected) -> {
            String got = actual.get(txnRef);
            if (!expected.equals(got)) {
                mismatches.merge(expected + " -> " + got, 1, Integer::sum);
            }
        });
        assertThat(mismatches).as("expected -> actual outcome mismatches").isEmpty();
        assertThat(actual).hasSameSizeAs(day.expectedOutcomes());
    }

    private void drainRefunds() throws InterruptedException {
        long deadline = System.currentTimeMillis() + 60_000;
        while (count("SELECT count(*) FROM refunds WHERE status NOT IN ('SUCCEEDED', 'DEAD')") > 0
                && System.currentTimeMillis() < deadline) {
            if (refunds.processDue() == 0) {
                Thread.sleep(25);
            }
        }
    }

    private long balance(String account) {
        return count("SELECT coalesce(sum(balance_paise), 0) FROM account_balances WHERE account_code = ?", account);
    }
}
