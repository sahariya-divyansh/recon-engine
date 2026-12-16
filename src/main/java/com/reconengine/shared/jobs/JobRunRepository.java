package com.reconengine.shared.jobs;

import com.reconengine.shared.persistence.Sql;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Durable record of batch job runs and their checkpoints. A run that crashed is resumed from its last
 * checkpoint instead of starting over; checkpoints are written in the same transaction as the work they
 * describe, so a batch is never applied twice or skipped.
 */
@Repository
public class JobRunRepository {

    private final JdbcClient jdbc;
    private final Clock clock;

    public JobRunRepository(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Resumes an unfinished run of this job, or starts a new one. Call only while holding the job's lock. */
    public JobRun startOrResume(String jobType, String jobKey) {
        var now = Sql.ts(clock.instant());
        Optional<JobRun> unfinished = jdbc.sql("""
                        SELECT * FROM job_runs
                        WHERE job_type = ? AND job_key = ?
                        ORDER BY id DESC LIMIT 1
                        """)
                .params(jobType, jobKey)
                .query(JobRunRepository::map)
                .optional()
                .filter(run -> !run.status().equals("SUCCEEDED"));
        if (unfinished.isPresent()) {
            return jdbc.sql("""
                            UPDATE job_runs
                            SET status = 'RUNNING', attempt = attempt + 1, heartbeat_at = ?, error = NULL
                            WHERE id = ?
                            RETURNING *
                            """)
                    .params(now, unfinished.get().id())
                    .query(JobRunRepository::map)
                    .single();
        }
        return jdbc.sql("""
                        INSERT INTO job_runs (job_type, job_key, status, started_at, heartbeat_at)
                        VALUES (?, ?, 'RUNNING', ?, ?)
                        RETURNING *
                        """)
                .params(jobType, jobKey, now, now)
                .query(JobRunRepository::map)
                .single();
    }

    public void checkpoint(long runId, String checkpointJson) {
        jdbc.sql("UPDATE job_runs SET checkpoint = ?::jsonb, heartbeat_at = ? WHERE id = ?")
                .params(checkpointJson, Sql.ts(clock.instant()), runId)
                .update();
    }

    public void succeed(long runId, String statsJson) {
        jdbc.sql("UPDATE job_runs SET status = 'SUCCEEDED', stats = ?::jsonb, finished_at = ? WHERE id = ?")
                .params(statsJson, Sql.ts(clock.instant()), runId)
                .update();
    }

    public void fail(long runId, String error) {
        jdbc.sql("UPDATE job_runs SET status = 'FAILED', error = ?, finished_at = ? WHERE id = ?")
                .params(error, Sql.ts(clock.instant()), runId)
                .update();
    }

    public Optional<JobRun> find(long runId) {
        return jdbc.sql("SELECT * FROM job_runs WHERE id = ?")
                .param(runId)
                .query(JobRunRepository::map)
                .optional();
    }

    public List<JobRun> history(String jobType, String jobKey, int limit) {
        return jdbc.sql("SELECT * FROM job_runs WHERE job_type = ? AND job_key = ? ORDER BY id DESC LIMIT ?")
                .params(jobType, jobKey, limit)
                .query(JobRunRepository::map)
                .list();
    }

    private static JobRun map(ResultSet rs, int rowNum) throws SQLException {
        return new JobRun(
                rs.getLong("id"),
                rs.getString("job_type"),
                rs.getString("job_key"),
                rs.getString("status"),
                rs.getString("checkpoint"),
                rs.getString("stats"),
                rs.getInt("attempt"),
                Sql.instant(rs, "started_at"),
                Sql.instant(rs, "finished_at"),
                rs.getString("error"));
    }
}
