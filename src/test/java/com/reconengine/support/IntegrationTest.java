package com.reconengine.support;

import com.reconengine.simulator.bank.SimulatedBank;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/**
 * Base class for tests against a real PostgreSQL (Testcontainers). All subclasses share one Spring context
 * and one container; each test starts from empty tables.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestInfrastructure.class)
public abstract class IntegrationTest {

    @Autowired
    protected JdbcTemplate jdbc;

    @Autowired
    protected ToggleableFaultInjector faults;

    @Autowired
    protected SimulatedBank bank;

    @BeforeEach
    void resetState() {
        jdbc.execute("""
                TRUNCATE payments, merchants, idempotency_keys, journal_entries, postings, account_balances,
                         statement_files, quarantined_lines, recon_groups, recon_entries, breaks, break_resolutions,
                         refunds, outbox_events, job_runs, audit_log
                RESTART IDENTITY CASCADE
                """);
        jdbc.execute("REFRESH MATERIALIZED VIEW mv_recon_daily_summary");
        faults.reset();
        bank.reset();
    }

    protected long count(String sql, Object... args) {
        Long value = jdbc.queryForObject(sql, Long.class, args);
        return value == null ? 0 : value;
    }
}
