package com.reconengine.recon.domain;

import java.time.Instant;

public record ResolutionProposal(
        long id,
        long breakId,
        ManualAction action,
        String note,
        String proposedBy,
        Instant proposedAt,
        String decision,
        String decidedBy,
        Instant decidedAt,
        String decisionNote) {}
