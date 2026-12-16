package com.reconengine.simulator.scenario;

import com.reconengine.ingestion.application.IngestionReport;
import com.reconengine.ingestion.application.IngestionService;
import com.reconengine.ingestion.domain.StatementSource;
import com.reconengine.ledger.application.LedgerService;
import com.reconengine.ledger.domain.JournalEntry;
import com.reconengine.payment.application.port.MerchantStore;
import com.reconengine.payment.domain.Merchant;
import com.reconengine.payment.domain.Payment;
import com.reconengine.payment.domain.PaymentAccounting;
import com.reconengine.payment.domain.PaymentStatus;
import com.reconengine.shared.domain.BusinessCalendar;
import com.reconengine.shared.domain.Money;
import com.reconengine.simulator.SimulatorProperties;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import javax.sql.DataSource;
import org.postgresql.PGConnection;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Generates a realistic, reproducible business day: our payment records, the NPCI settlement report and
 * the nodal bank statement, with every kind of discrepancy mixed in at realistic rates, plus the ground
 * truth for each transaction. Same seed, same day.
 *
 * <p>Payments are loaded straight into the database (COPY) rather than through the payment API, which is
 * what makes generating a million transactions take seconds.
 */
@Component
public class ScenarioGenerator {

    private static final int BATCH = 20_000;
    private static final List<Merchant> MERCHANTS = List.of(
            new Merchant("M_GROCERY", "FreshCart Groceries", "freshcart@axis", 0),
            new Merchant("M_TRAVEL", "TripNest Travel", "tripnest@hdfc", 150),
            new Merchant("M_FOOD", "Tiffin Express", "tiffinexpress@icici", 30));
    private static final String[] PAYER_BANKS = {"okhdfc", "oksbi", "okaxis", "okicici", "ybl", "paytm", "ibl"};
    private static final String[] NAMES = {"RAHUL KUMAR", "PRIYA SHARMA", "AMIT VERMA", "SNEHA IYER", "ARJUN REDDY"};

    private final DataSource dataSource;
    private final MerchantStore merchants;
    private final LedgerService ledger;
    private final IngestionService ingestion;
    private final TransactionTemplate tx;
    private final SimulatorProperties properties;

    public ScenarioGenerator(
            DataSource dataSource,
            MerchantStore merchants,
            LedgerService ledger,
            IngestionService ingestion,
            TransactionTemplate tx,
            SimulatorProperties properties) {
        this.dataSource = dataSource;
        this.merchants = merchants;
        this.ledger = ledger;
        this.ingestion = ingestion;
        this.tx = tx;
        this.properties = properties;
    }

    public GeneratedDay generate(LocalDate businessDate, int transactions, long seed) {
        if (transactions < 1 || transactions > 5_000_000) {
            throw new IllegalArgumentException("transactions must be between 1 and 5,000,000");
        }
        ensureMerchants();
        Random random = new Random(seed);
        Path dir = Path.of(properties.outputDir(), businessDate.toString() + "-" + seed);
        Path npciFile = dir.resolve("npci-" + businessDate + ".csv");
        Path bankFile = dir.resolve("bank-" + businessDate + ".csv");
        Map<Scenario, Integer> counts = new EnumMap<>(Scenario.class);
        Map<String, String> expected = new HashMap<>(transactions * 2);
        int[] cumulative = cumulativeWeights();
        // Each generation run gets its own RRN block, so several days or seeds never collide.
        long rrnBase = Math.floorMod(seed * 7_919L + businessDate.toEpochDay() * 104_729L, 90_000L) * 1_000_000L;

        try {
            Files.createDirectories(dir);
            try (BufferedWriter npci = Files.newBufferedWriter(npciFile, StandardCharsets.UTF_8);
                    BufferedWriter bank = Files.newBufferedWriter(bankFile, StandardCharsets.UTF_8)) {
                npci.write("txn_id,rrn,txn_time,payer_vpa,payee_vpa,amount,status,response_code\n");
                bank.write("txn_time,narration,utr,type,amount\n");
                List<Payment> batch = new ArrayList<>(BATCH);
                Instant dayStart = BusinessCalendar.startOf(businessDate);
                for (int i = 0; i < transactions; i++) {
                    Scenario scenario = pick(random, cumulative);
                    counts.merge(scenario, 1, Integer::sum);
                    Txn txn = randomTxn(random, i, dayStart, rrnBase);
                    Payment payment = write(scenario, txn, businessDate, npci, bank, random);
                    if (payment != null) {
                        batch.add(payment);
                        expected.put(payment.id().toString(), scenario.expectedOutcome());
                    } else if (scenario == Scenario.MISSING_IN_INTERNAL) {
                        expected.put(txn.id.toString(), scenario.expectedOutcome());
                    }
                    if (batch.size() == BATCH) {
                        persist(batch);
                        batch.clear();
                    }
                    if (random.nextInt(2_000) == 0) {
                        noise(random, npci, bank, dayStart);
                    }
                }
                persist(batch);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }

        List<IngestionReport> reports = List.of(
                ingest(StatementSource.NPCI, npciFile, businessDate),
                ingest(StatementSource.BANK, bankFile, businessDate));
        return new GeneratedDay(
                businessDate,
                transactions,
                counts,
                expected,
                counts.getOrDefault(Scenario.UNIDENTIFIED_CREDIT, 0),
                npciFile.toString(),
                bankFile.toString(),
                reports);
    }

    private record Txn(
            UUID id, String rrn, Merchant merchant, String payerVpa, String payerName, long amountPaise, Instant at) {}

    private Txn randomTxn(Random random, int index, Instant dayStart, long rrnBase) {
        Instant at = dayStart.plusSeconds(60 + random.nextInt(86_400 - 1_800)).plusMillis(random.nextInt(1000));
        UUID id = timeOrderedUuid(at, random);
        String rrn = String.format("4%011d", rrnBase + index);
        Merchant merchant = MERCHANTS.get(random.nextInt(MERCHANTS.size()));
        // Unique payer per transaction keeps fuzzy matching unambiguous in the ground truth.
        String payer = "cust" + index + "x" + Long.toString(random.nextInt(1 << 20), 36) + "@"
                + PAYER_BANKS[random.nextInt(PAYER_BANKS.length)];
        long amount = (2 + random.nextInt(5_000)) * 100L + (random.nextBoolean() ? 0 : random.nextInt(100));
        return new Txn(id, rrn, merchant, payer, NAMES[random.nextInt(NAMES.length)], amount, at);
    }

    /** Writes the scenario's NPCI and bank lines; returns our payment record, or null if we have none. */
    private Payment write(
            Scenario scenario, Txn t, LocalDate date, BufferedWriter npci, BufferedWriter bank, Random random)
            throws IOException {
        switch (scenario) {
            case CLEAN_SUCCESS -> {
                npciLine(npci, t, "SUCCESS");
                bankLine(bank, t, t.amountPaise, true, random);
                return payment(t, PaymentStatus.SUCCESS, t.rrn, date);
            }
            case SUCCESS_BANK_WITHOUT_RRN -> {
                npciLine(npci, t, random.nextInt(10) == 0 ? "DEEMED" : "SUCCESS");
                bankLine(bank, t, t.amountPaise, false, random);
                return payment(t, PaymentStatus.SUCCESS, t.rrn, date);
            }
            case CLEAN_FAILURE -> {
                npciLine(npci, t, "FAILED");
                return payment(t, PaymentStatus.FAILED, t.rrn, date);
            }
            case DEBITED_NOT_CONFIRMED -> {
                npciLine(npci, t, "SUCCESS");
                bankLine(bank, t, t.amountPaise, true, random);
                return payment(t, PaymentStatus.FAILED, t.rrn, date);
            }
            case LATE_SUCCESS -> {
                npciLine(npci, t, "SUCCESS");
                bankLine(bank, t, t.amountPaise, true, random);
                return payment(t, PaymentStatus.PENDING, null, date);
            }
            case LATE_FAILURE -> {
                npciLine(npci, t, "FAILED");
                return payment(t, PaymentStatus.PENDING, null, date);
            }
            case STUCK_PENDING -> {
                return payment(t, PaymentStatus.PENDING, null, date);
            }
            case DUPLICATE_CREDIT -> {
                npciLine(npci, t, "SUCCESS");
                bankLine(bank, t, t.amountPaise, true, random);
                bankLine(bank, t, t.amountPaise, true, random);
                return payment(t, PaymentStatus.SUCCESS, t.rrn, date);
            }
            case MISSING_IN_BANK -> {
                npciLine(npci, t, "SUCCESS");
                return payment(t, PaymentStatus.SUCCESS, t.rrn, date);
            }
            case UNIDENTIFIED_CREDIT -> {
                Txn stranger = new Txn(
                        t.id, "9" + t.rrn.substring(1), t.merchant, "x" + t.payerVpa, t.payerName, t.amountPaise, t.at);
                bankLine(bank, stranger, stranger.amountPaise, true, random);
                return null;
            }
            case AMOUNT_MISMATCH -> {
                npciLine(npci, t, "SUCCESS");
                bankLine(bank, t, t.amountPaise - 100, true, random);
                return payment(t, PaymentStatus.SUCCESS, t.rrn, date);
            }
            case MISSING_IN_NPCI -> {
                bankLine(bank, t, t.amountPaise, true, random);
                return payment(t, PaymentStatus.SUCCESS, t.rrn, date);
            }
            case FALSE_SUCCESS -> {
                npciLine(npci, t, "FAILED");
                return payment(t, PaymentStatus.SUCCESS, t.rrn, date);
            }
            case MISSING_IN_INTERNAL -> {
                npciLine(npci, t, "SUCCESS");
                bankLine(bank, t, t.amountPaise, true, random);
                return null;
            }
        }
        throw new IllegalStateException("unhandled scenario " + scenario);
    }

    private static void npciLine(BufferedWriter out, Txn t, String status) throws IOException {
        String code = status.equals("FAILED") ? "U30" : status.equals("DEEMED") ? "RB" : "00";
        out.write(t.id + "," + t.rrn + ","
                + t.at.plusMillis(250).atZone(BusinessCalendar.IST).toOffsetDateTime() + "," + t.payerVpa + ","
                + t.merchant.vpa() + "," + rupees(t.amountPaise) + "," + status + "," + code + "\n");
    }

    private static void bankLine(BufferedWriter out, Txn t, long amountPaise, boolean withRrn, Random random)
            throws IOException {
        Instant creditedAt = t.at.plusSeconds(1 + random.nextInt(300));
        String narration = "UPI/CR/" + (withRrn ? t.rrn : "NA") + "/" + t.payerName + "/" + t.payerVpa;
        // Half of the credits carry the UTR column; the rest only have it inside the narration.
        String utr = withRrn && random.nextBoolean() ? t.rrn : "";
        out.write(creditedAt.atZone(BusinessCalendar.IST).toOffsetDateTime() + "," + narration + "," + utr + ",CR,\""
                + rupees(amountPaise) + "\"\n");
    }

    /** Lines a real file contains that are not credits for us: debits and the occasional corrupt row. */
    private static void noise(Random random, BufferedWriter npci, BufferedWriter bank, Instant dayStart)
            throws IOException {
        Instant at = dayStart.plusSeconds(random.nextInt(80_000));
        bank.write(at.atZone(BusinessCalendar.IST).toOffsetDateTime()
                + ",NEFT/SETTLEMENT/MERCHANT PAYOUT,,DR,\"50,000.00\"\n");
        if (random.nextBoolean()) {
            bank.write("garbage line without enough fields\n");
        } else {
            npci.write("not-a-uuid,12AB,yesterday,bad vpa,x@y,abc,MAYBE,00\n");
        }
    }

    private static String rupees(long paise) {
        return Money.ofPaise(paise).toRupees().toPlainString();
    }

    private static Payment payment(Txn t, PaymentStatus status, String rrn, LocalDate date) {
        return new Payment(
                t.id,
                t.merchant.id(),
                "ORD-" + t.id,
                t.payerVpa,
                Money.ofPaise(t.amountPaise),
                status,
                rrn,
                status == PaymentStatus.FAILED ? "U30: debit failed" : null,
                date,
                0,
                t.at,
                t.at);
    }

    private void persist(List<Payment> batch) {
        if (batch.isEmpty()) {
            return;
        }
        Map<String, Merchant> byId = new HashMap<>();
        MERCHANTS.forEach(m -> byId.put(m.id(), m));
        List<JournalEntry> entries = batch.stream()
                .filter(p -> p.status() == PaymentStatus.SUCCESS)
                .map(p -> PaymentAccounting.success(p, byId.get(p.merchantId())))
                .toList();
        tx.executeWithoutResult(status -> {
            copyPayments(batch);
            ledger.post(entries);
        });
    }

    private void copyPayments(List<Payment> batch) {
        StringBuilder csv = new StringBuilder(batch.size() * 200);
        for (Payment p : batch) {
            csv.append(p.id())
                    .append(',')
                    .append(p.merchantId())
                    .append(',')
                    .append(p.merchantOrderId())
                    .append(',')
                    .append(p.payerVpa())
                    .append(',')
                    .append(p.amount().paise())
                    .append(',')
                    .append(p.status())
                    .append(',')
                    .append(p.rrn() == null ? "" : p.rrn())
                    .append(',')
                    .append(p.failureReason() == null ? "" : '"' + p.failureReason() + '"')
                    .append(',')
                    .append(p.businessDate())
                    .append(',')
                    .append(p.createdAt().atOffset(ZoneOffset.UTC))
                    .append(',')
                    .append(p.updatedAt().atOffset(ZoneOffset.UTC))
                    .append('\n');
        }
        Connection connection = DataSourceUtils.getConnection(dataSource);
        try {
            connection.unwrap(PGConnection.class).getCopyAPI().copyIn("""
                            COPY payments (id, merchant_id, merchant_order_id, payer_vpa, amount_paise, status, rrn,
                                           failure_reason, business_date, created_at, updated_at)
                            FROM STDIN WITH (FORMAT csv)
                            """, new StringReader(csv.toString()));
        } catch (SQLException | IOException e) {
            throw new DataAccessResourceFailureException("COPY into payments failed", e);
        } finally {
            DataSourceUtils.releaseConnection(connection, dataSource);
        }
    }

    private IngestionReport ingest(StatementSource source, Path file, LocalDate date) {
        try (InputStream in = Files.newInputStream(file)) {
            return ingestion.ingest(source, file.getFileName().toString(), date, in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void ensureMerchants() {
        tx.executeWithoutResult(status -> MERCHANTS.forEach(m -> {
            if (merchants.find(m.id()).isEmpty()) {
                merchants.insert(m);
            }
        }));
    }

    private static int[] cumulativeWeights() {
        Scenario[] scenarios = Scenario.values();
        int[] cumulative = new int[scenarios.length];
        int sum = 0;
        for (int i = 0; i < scenarios.length; i++) {
            sum += scenarios[i].weight();
            cumulative[i] = sum;
        }
        return cumulative;
    }

    private static Scenario pick(Random random, int[] cumulative) {
        int roll = random.nextInt(cumulative[cumulative.length - 1]);
        for (int i = 0; i < cumulative.length; i++) {
            if (roll < cumulative[i]) {
                return Scenario.values()[i];
            }
        }
        throw new IllegalStateException();
    }

    private static UUID timeOrderedUuid(Instant at, Random random) {
        long msb = (at.toEpochMilli() << 16) | (0x7L << 12) | random.nextInt(1 << 12);
        long lsb = (random.nextLong() & 0x3FFF_FFFF_FFFF_FFFFL) | 0x8000_0000_0000_0000L;
        return new UUID(msb, lsb);
    }
}
