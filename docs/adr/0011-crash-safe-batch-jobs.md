# 0011: Crash-safe batch jobs: advisory lock + checkpoints

## Decision
- **One run at a time, cluster-wide:** a session-level `pg_try_advisory_lock` on a dedicated connection.
  If the process dies, the connection drops and PostgreSQL releases the lock. There are no stale lock rows
  and no lease timing to tune.
- **Resumable:** `job_runs.checkpoint` records the last completed step and, while classifying, the last
  group id. Each batch's work and its checkpoint commit in one transaction, so after a crash the next run
  resumes exactly where the last commit left off: nothing is skipped and nothing is applied twice.

`CrashRecoveryIT` kills a run mid-classification and checks that the resumed run reaches the ground truth.
