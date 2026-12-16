package com.reconengine.shared.jobs;

import java.time.Instant;

public record JobRun(
        long id,
        String jobType,
        String jobKey,
        String status,
        String checkpoint,
        String stats,
        int attempt,
        Instant startedAt,
        Instant finishedAt,
        String error) {}
