package com.reconengine.recon.application.port;

import com.reconengine.recon.domain.Break;
import com.reconengine.recon.domain.BreakStatus;
import com.reconengine.recon.domain.BreakType;
import com.reconengine.recon.domain.ManualAction;
import com.reconengine.recon.domain.ResolutionProposal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public interface BreakStore {

    /** Inserts new breaks; returns the new break id for each group id. */
    Map<Long, Long> insert(List<Break> breaks);

    Optional<Break> find(long id);

    /** Reads the break with a row lock, serialising concurrent reviewers. */
    Optional<Break> lock(long id);

    List<Break> list(BreakStatus status, BreakType type, long afterId, int limit);

    void updateStatus(long id, BreakStatus status, Instant resolvedAt, String note);

    ResolutionProposal insertProposal(long breakId, ManualAction action, String note, String proposedBy, Instant at);

    Optional<ResolutionProposal> findPendingProposal(long breakId, long proposalId);

    void decide(long proposalId, String decision, String decidedBy, Instant at, String note);

    List<ResolutionProposal> proposals(long breakId);

    record AuditRecord(
            String table, String operation, String actor, Instant changedAt, String oldValues, String newValues) {}

    List<AuditRecord> history(long breakId);
}
