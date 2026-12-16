package com.reconengine.recon.application;

import com.reconengine.outbox.application.Outbox;
import com.reconengine.outbox.application.OutboxEvent;
import com.reconengine.recon.application.port.ReconStore;
import com.reconengine.shared.domain.FaultInjector;
import com.reconengine.shared.error.ConflictException;
import com.reconengine.shared.jobs.AdvisoryLock;
import com.reconengine.shared.jobs.JobRun;
import com.reconengine.shared.jobs.JobRunRepository;
import com.reconengine.shared.security.CurrentActor;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.function.IntSupplier;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Runs reconciliation for a business date as a crash-safe job.
 *
 * <ul>
 *   <li>A PostgreSQL advisory lock guarantees one run at a time across all application instances.
 *   <li>Every step commits together with its checkpoint, so a crashed run resumes where it stopped and no
 *       batch is applied twice.
 *   <li>Matching steps are set-based SQL over the whole day; only the decision table runs in Java, in
 *       keyset-paginated batches.
 * </ul>
 */
@Service
public class ReconRunService {

    public static final String JOB_TYPE = "RECONCILIATION";
    private static final String LOCK_NAME = "job:reconciliation";
    private static final Logger log = LoggerFactory.getLogger(ReconRunService.class);

    enum Step {
        EXTRACT_INTERNAL,
        GROUP_BY_TXN_REF,
        ASSIGN_RRN,
        LINK_BANK_BY_RRN,
        LINK_BANK_FUZZY,
        ORPHAN_BANK_CREDITS,
        CLASSIFY,
        REFRESH_REPORTS
    }

    /** Persisted after every unit of work. */
    record Checkpoint(Step completedStep, long classifyCursor, Map<String, Long> stats) {

        static Checkpoint initial() {
            return new Checkpoint(null, 0, new LinkedHashMap<>());
        }

        boolean done(Step step) {
            return completedStep != null && completedStep.ordinal() >= step.ordinal();
        }
    }

    private final ReconStore store;
    private final ClassificationApplier applier;
    private final JobRunRepository jobs;
    private final Outbox outbox;
    private final DataSource dataSource;
    private final TransactionTemplate tx;
    private final MatchingProperties properties;
    private final ExecutorService executor;
    private final JsonMapper json;
    private final FaultInjector faults;
    private final MeterRegistry meters;

    public ReconRunService(
            ReconStore store,
            ClassificationApplier applier,
            JobRunRepository jobs,
            Outbox outbox,
            DataSource dataSource,
            TransactionTemplate tx,
            MatchingProperties properties,
            ExecutorService reconExecutor,
            JsonMapper json,
            FaultInjector faults,
            MeterRegistry meters) {
        this.store = store;
        this.applier = applier;
        this.jobs = jobs;
        this.outbox = outbox;
        this.dataSource = dataSource;
        this.tx = tx;
        this.properties = properties;
        this.executor = reconExecutor;
        this.json = json;
        this.faults = faults;
        this.meters = meters;
    }

    /** Runs to completion on the calling thread. */
    public JobRun run(LocalDate businessDate) {
        AdvisoryLock lock = acquireLock();
        JobRun run = startRun(businessDate);
        return execute(lock, run, businessDate);
    }

    /** Starts a run in the background and returns immediately with its id. */
    public JobRun submit(LocalDate businessDate) {
        AdvisoryLock lock = acquireLock();
        JobRun run;
        try {
            run = startRun(businessDate);
        } catch (RuntimeException e) {
            lock.close();
            throw e;
        }
        String actor = CurrentActor.get();
        executor.submit(() -> CurrentActor.runAs(actor.replaceFirst("^(user|system):", "recon-run-by-"), () -> {
            try {
                execute(lock, run, businessDate);
            } catch (RuntimeException e) {
                log.error("Reconciliation run {} for {} failed", run.id(), businessDate, e);
            }
        }));
        return run;
    }

    public List<JobRun> history(LocalDate businessDate) {
        return jobs.history(JOB_TYPE, businessDate.toString(), 20);
    }

    private AdvisoryLock acquireLock() {
        return AdvisoryLock.tryAcquire(dataSource, LOCK_NAME)
                .orElseThrow(() -> new ConflictException("A reconciliation run is already in progress"));
    }

    private JobRun startRun(LocalDate businessDate) {
        return tx.execute(status -> jobs.startOrResume(JOB_TYPE, businessDate.toString()));
    }

    private JobRun execute(AdvisoryLock lock, JobRun run, LocalDate date) {
        Timer.Sample sample = Timer.start(meters);
        try (lock) {
            Checkpoint checkpoint = readCheckpoint(run);
            if (checkpoint.completedStep() != null) {
                log.info("Resuming reconciliation run {} for {} after {}", run.id(), date, checkpoint.completedStep());
            }
            LocalDate orphanCutoff = date.minusDays(properties.settlementWindowDays());
            checkpoint = step(
                    run,
                    checkpoint,
                    Step.EXTRACT_INTERNAL,
                    () -> store.extractInternal(date.minusDays(properties.internalLookbackDays()), date));
            checkpoint = step(run, checkpoint, Step.GROUP_BY_TXN_REF, () -> store.groupByTxnRef(date));
            checkpoint = step(run, checkpoint, Step.ASSIGN_RRN, store::assignGroupRrns);
            checkpoint = step(run, checkpoint, Step.LINK_BANK_BY_RRN, () -> store.linkBankCreditsByRrn(date));
            checkpoint = step(
                    run,
                    checkpoint,
                    Step.LINK_BANK_FUZZY,
                    () -> store.linkBankCreditsFuzzy(date, properties.fuzzyTimeWindow()));
            checkpoint = step(run, checkpoint, Step.ORPHAN_BANK_CREDITS, () -> store.createOrphanGroups(orphanCutoff));
            checkpoint = classify(run, checkpoint, date);
            checkpoint = step(run, checkpoint, Step.REFRESH_REPORTS, () -> {
                store.refreshDailySummary();
                return 0;
            });

            Map<String, Long> stats = checkpoint.stats();
            tx.executeWithoutResult(status -> {
                jobs.succeed(run.id(), json.writeValueAsString(stats));
                Map<String, Object> payload = new LinkedHashMap<>(stats);
                payload.put("businessDate", date.toString());
                payload.put("runId", run.id());
                outbox.append(
                        new OutboxEvent("RECON_RUN", String.valueOf(run.id()), "ReconciliationCompleted", payload));
            });
            log.info("Reconciliation run {} for {} succeeded: {}", run.id(), date, stats);
            return jobs.find(run.id()).orElseThrow();
        } catch (RuntimeException e) {
            tx.executeWithoutResult(status -> jobs.fail(run.id(), e.toString()));
            throw e;
        } finally {
            sample.stop(meters.timer("recon.run.duration"));
        }
    }

    private Checkpoint step(JobRun run, Checkpoint checkpoint, Step step, IntSupplier work) {
        if (checkpoint.done(step)) {
            return checkpoint;
        }
        long started = System.nanoTime();
        Checkpoint next = tx.execute(status -> {
            int affected = work.getAsInt();
            Map<String, Long> stats = new LinkedHashMap<>(checkpoint.stats());
            stats.put(statName(step), (long) affected);
            Checkpoint done = new Checkpoint(step, checkpoint.classifyCursor(), stats);
            jobs.checkpoint(run.id(), json.writeValueAsString(done));
            return done;
        });
        recordStep(run, step, started, next.stats().get(statName(step)));
        return next;
    }

    private void recordStep(JobRun run, Step step, long startedNanos, long affected) {
        long elapsed = System.nanoTime() - startedNanos;
        meters.timer("recon.run.step.duration", "step", step.name()).record(Duration.ofNanos(elapsed));
        log.info("Run {} step {} affected {} rows in {} ms", run.id(), step, affected, elapsed / 1_000_000);
    }

    private Checkpoint classify(JobRun run, Checkpoint start, LocalDate date) {
        long started = System.nanoTime();
        Checkpoint checkpoint = start;
        while (!checkpoint.done(Step.CLASSIFY)) {
            Checkpoint current = checkpoint;
            checkpoint = tx.execute(status -> {
                List<Long> ids = store.openGroupIds(date, current.classifyCursor(), properties.classifyBatchSize());
                Map<String, Long> stats = new LinkedHashMap<>(current.stats());
                Checkpoint next;
                if (ids.isEmpty()) {
                    next = new Checkpoint(Step.CLASSIFY, current.classifyCursor(), stats);
                } else {
                    var result = applier.apply(date, store.loadSnapshots(ids));
                    stats.merge("groupsMatched", (long) result.matched(), Long::sum);
                    stats.merge("breaksDetected", (long) result.broken(), Long::sum);
                    stats.merge("groupsWaiting", (long) result.waiting(), Long::sum);
                    next = new Checkpoint(current.completedStep(), ids.getLast(), stats);
                }
                faults.at("recon.classify.before-commit");
                jobs.checkpoint(run.id(), json.writeValueAsString(next));
                return next;
            });
        }
        long classified = checkpoint.stats().getOrDefault("groupsMatched", 0L)
                + checkpoint.stats().getOrDefault("breaksDetected", 0L)
                + checkpoint.stats().getOrDefault("groupsWaiting", 0L);
        recordStep(run, Step.CLASSIFY, started, classified);
        return checkpoint;
    }

    private Checkpoint readCheckpoint(JobRun run) {
        if (run.checkpoint() == null || run.checkpoint().equals("{}")) {
            return Checkpoint.initial();
        }
        return json.readValue(run.checkpoint(), Checkpoint.class);
    }

    private static String statName(Step step) {
        return switch (step) {
            case EXTRACT_INTERNAL -> "internalEntriesExtracted";
            case GROUP_BY_TXN_REF -> "entriesGrouped";
            case ASSIGN_RRN -> "groupRrnsAssigned";
            case LINK_BANK_BY_RRN -> "bankCreditsLinkedByRrn";
            case LINK_BANK_FUZZY -> "bankCreditsLinkedFuzzy";
            case ORPHAN_BANK_CREDITS -> "orphanBankCredits";
            case CLASSIFY -> "groupsClassified";
            case REFRESH_REPORTS -> "reportsRefreshed";
        };
    }
}
