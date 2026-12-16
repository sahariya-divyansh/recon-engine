package com.reconengine.benchmark;

import static org.assertj.core.api.Assertions.assertThat;

import com.reconengine.recon.application.ReconRunService;
import com.reconengine.recon.application.port.ReconStore;
import com.reconengine.simulator.scenario.GeneratedDay;
import com.reconengine.simulator.scenario.ScenarioGenerator;
import com.reconengine.support.IntegrationTest;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

/**
 * Throughput benchmark. Not part of the normal build: {@code ./mvnw -Pbenchmark verify}. Size with
 * {@code -Dbench.transactions=...}. Results are appended to {@code target/benchmark.md}.
 */
@Tag("benchmark")
@TestPropertySource(properties = "recon.matching.classify-batch-size=5000")
class ReconBenchmarkIT extends IntegrationTest {

    static final LocalDate DAY = LocalDate.of(2026, 10, 5);

    @Autowired
    ScenarioGenerator generator;

    @Autowired
    ReconRunService recon;

    @Autowired
    ReconStore store;

    private final List<String> report = new ArrayList<>();

    @BeforeEach
    void resetStatementStats() {
        jdbc.execute("CREATE EXTENSION IF NOT EXISTS pg_stat_statements");
        jdbc.execute("SELECT pg_stat_statements_reset()");
    }

    @AfterEach
    void writeTopStatements() throws IOException {
        List<String> rows = jdbc.query(
                """
                SELECT round(total_exec_time)::bigint AS ms, calls, regexp_replace(left(query, 140), '\\s+', ' ', 'g') AS q
                FROM pg_stat_statements
                WHERE query NOT ILIKE '%pg_stat_statements%'
                ORDER BY total_exec_time DESC
                LIMIT 12
                """,
                (rs, i) -> "| %,d ms | %,d | `%s` |"
                        .formatted(
                                rs.getLong("ms"),
                                rs.getLong("calls"),
                                rs.getString("q").replace("|", "\\|")));
        Path out = Path.of("target", "benchmark-sql.md");
        List<String> lines = new ArrayList<>(List.of("", "| Total | Calls | Statement |", "|---|---|---|"));
        lines.addAll(rows);
        Files.write(out, lines, java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
    }

    @Test
    void reconcileOneBusinessDay() throws IOException {
        int transactions = Integer.getInteger("bench.transactions", 1_000_000);

        long start = System.nanoTime();
        GeneratedDay day = generator.generate(DAY, transactions, 2026L);
        Duration generateAndIngest = since(start);

        start = System.nanoTime();
        recon.run(DAY);
        Duration sameDayRun = since(start);

        start = System.nanoTime();
        var run = recon.run(DAY.plusDays(1));
        Duration nextDayRun = since(start);

        long entries = count("SELECT count(*) FROM recon_entries");
        long breaks = count("SELECT count(*) FROM breaks");
        assertThat(count("SELECT count(*) FROM recon_groups WHERE status = 'OPEN'"))
                .isZero();

        row("Transactions generated", "%,d".formatted(transactions));
        row("Records reconciled (internal + NPCI + bank)", "%,d".formatted(entries));
        row("Breaks detected", "%,d".formatted(breaks));
        row("Generate + ingest both files (COPY)", seconds(generateAndIngest));
        row("Run 1: same day (matching + classification)", seconds(sameDayRun));
        row("Run 2: next day (late items classified)", seconds(nextDayRun));
        row("Records per second, run 1", "%,.0f".formatted(entries / (sameDayRun.toMillis() / 1000.0)));
        row("Run 2 stats", run.stats());
        assertThat(day.expectedOutcomes())
                .hasSize((int) count("SELECT count(*) FROM recon_groups WHERE txn_ref NOT LIKE 'BANK-LINE:%'"));
        write("Full day", report);
    }

    /** The same linking step done the naive way (one lookup and one update per bank line) and set-based. */
    @Test
    void setBasedMatchingVersusRowByRow() throws IOException {
        int transactions = Integer.getInteger("bench.linking.transactions", 50_000);
        generator.generate(DAY, transactions, 99L);
        store.extractInternal(DAY, DAY);
        store.groupByTxnRef(DAY);
        store.assignGroupRrns();
        // Fresh statistics so both approaches get good plans; the comparison is about round trips, not a
        // planner handicap.
        jdbc.execute("ANALYZE recon_groups");
        jdbc.execute("ANALYZE recon_entries");
        List<Map<String, Object>> bankLines = jdbc.queryForList(
                "SELECT business_date, id, rrn FROM recon_entries WHERE source = 'BANK' AND rrn IS NOT NULL");

        long start = System.nanoTime();
        for (Map<String, Object> line : bankLines) {
            List<Long> group =
                    jdbc.queryForList("SELECT id FROM recon_groups WHERE rrn = ?", Long.class, line.get("rrn"));
            if (!group.isEmpty()) {
                jdbc.update(
                        "UPDATE recon_entries SET group_id = ?, match_method = 'RRN' WHERE business_date = ? AND id = ?",
                        java.util.Collections.min(group),
                        line.get("business_date"),
                        line.get("id"));
            }
        }
        Duration rowByRow = since(start);

        jdbc.update("UPDATE recon_entries SET group_id = NULL, match_method = NULL WHERE source = 'BANK'");
        start = System.nanoTime();
        int linked = store.linkBankCreditsByRrn(DAY);
        Duration setBased = since(start);

        assertThat(linked).isGreaterThan(0);
        row("Bank lines linked by RRN", "%,d".formatted(linked));
        row("Row by row (N+1 queries)", seconds(rowByRow));
        row("Set-based (one statement)", seconds(setBased));
        row("Speed-up", "%.1fx".formatted((double) rowByRow.toNanos() / setBased.toNanos()));
        write("Linking: set-based vs row-by-row", report);
    }

    private void row(String metric, String value) {
        report.add("| " + metric + " | " + value + " |");
    }

    private static void write(String title, List<String> rows) throws IOException {
        Path out = Path.of("target", "benchmark.md");
        List<String> lines = new ArrayList<>();
        lines.add("");
        lines.add("### " + title);
        lines.add("");
        lines.add("| Metric | Value |");
        lines.add("|---|---|");
        lines.addAll(rows);
        Files.write(out, lines, java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
        lines.forEach(System.out::println);
    }

    private static Duration since(long startNanos) {
        return Duration.ofNanos(System.nanoTime() - startNanos);
    }

    private static String seconds(Duration duration) {
        return "%.2f s".formatted(duration.toMillis() / 1000.0);
    }
}
