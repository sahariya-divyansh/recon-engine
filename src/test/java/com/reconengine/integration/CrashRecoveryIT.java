package com.reconengine.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reconengine.recon.application.ReconRunService;
import com.reconengine.refund.application.RefundService;
import com.reconengine.reporting.application.ReportQueries;
import com.reconengine.simulator.SimulatorProperties;
import com.reconengine.simulator.scenario.GeneratedDay;
import com.reconengine.simulator.scenario.ScenarioGenerator;
import com.reconengine.support.IntegrationTest;
import com.reconengine.support.ToggleableFaultInjector.InjectedCrash;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.Environment;

/** Crashes the system at random points and proves that no rupee is lost or paid twice. */
class CrashRecoveryIT extends IntegrationTest {

    static final LocalDate DAY = LocalDate.of(2026, 11, 9);

    @Autowired
    ScenarioGenerator generator;

    @Autowired
    ReconRunService recon;

    @Autowired
    RefundService refunds;

    @Autowired
    ReportQueries reports;

    @Autowired
    Environment environment;

    @AfterEach
    void restoreBank() {
        bank.reconfigure(Binder.get(environment)
                .bind("recon.simulator", Bindable.of(SimulatorProperties.class))
                .orElseGet(() -> new SimulatorProperties(0.9, 0.05, 0.03, 0.03, 0.03, true, "target/generated")));
    }

    @Test
    void aReconciliationRunThatCrashesResumesFromItsCheckpoint() {
        GeneratedDay day = generator.generate(DAY, 5_000, 3L);
        faults.crashWhen("recon.classify.before-commit", hit -> hit == 4);

        assertThatThrownBy(() -> recon.run(DAY)).isInstanceOf(InjectedCrash.class);
        assertThat(jdbc.queryForObject("SELECT status FROM job_runs ORDER BY id DESC LIMIT 1", String.class))
                .isEqualTo("FAILED");

        faults.reset();
        var resumed = recon.run(DAY);
        assertThat(resumed.attempt()).isEqualTo(2);
        assertThat(resumed.status()).isEqualTo("SUCCEEDED");
        recon.run(DAY.plusDays(1));

        Map<String, String> actual = new java.util.HashMap<>();
        jdbc.query("SELECT txn_ref, outcome FROM recon_groups", rs -> {
            actual.put(rs.getString(1), rs.getString(2));
        });
        day.expectedOutcomes()
                .forEach((ref, expected) -> assertThat(actual.get(ref)).as(ref).isEqualTo(expected));
        assertThat(count("SELECT count(*) FROM breaks"))
                .isEqualTo(count("SELECT count(DISTINCT group_id) FROM breaks"));
    }

    @Test
    void refundsArePaidExactlyOnceDespiteCrashesTimeoutsAndConcurrentWorkers() throws Exception {
        generator.generate(DAY, 8_000, 5L);
        recon.run(DAY);
        recon.run(DAY.plusDays(1));
        long queued = count("SELECT count(*) FROM refunds");
        assertThat(queued).isGreaterThan(50);

        // A hostile bank: frequent rejections and timeouts, including timeouts AFTER the money moved, and
        // no protection against duplicate refund references. Workers also crash at random.
        bank.reconfigure(new SimulatorProperties(0.9, 0.05, 0.10, 0.10, 0.10, false, "target/generated"));
        faults.crashRandomly("refund.before-bank-call", 0.05);
        faults.crashRandomly("refund.after-bank-call", 0.15);

        AtomicBoolean done = new AtomicBoolean();
        List<Future<?>> workers = new ArrayList<>();
        try (var pool = Executors.newFixedThreadPool(8)) {
            for (int i = 0; i < 8; i++) {
                workers.add(pool.submit(() -> {
                    while (!done.get()) {
                        if (refunds.processDue() == 0) {
                            Thread.sleep(20);
                        }
                    }
                    return null;
                }));
            }
            long deadline = System.currentTimeMillis() + 120_000;
            while (count("SELECT count(*) FROM refunds WHERE status NOT IN ('SUCCEEDED', 'DEAD')") > 0
                    && System.currentTimeMillis() < deadline) {
                Thread.sleep(200);
            }
            done.set(true);
            for (Future<?> worker : workers) {
                worker.get();
            }
        }

        assertThat(count("SELECT count(*) FROM refunds WHERE status = 'SUCCEEDED'"))
                .isEqualTo(queued);
        jdbc.query("SELECT refund_ref FROM refunds", rs -> {
            String ref = rs.getString(1);
            assertThat(bank.executionsOf(ref)).as("bank executions of %s", ref).isEqualTo(1);
        });
        assertThat(count("SELECT balance_paise FROM account_balances WHERE account_code = 'CUSTOMER_REFUND_PAYABLE'"))
                .isZero();
        assertThat(reports.nodalProof().differencePaise()).isZero();
        assertThat(count("SELECT count(*) FROM breaks WHERE status = 'AUTO_RESOLVING'"))
                .isZero();
    }
}
