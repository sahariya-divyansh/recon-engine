package com.reconengine.ingestion.application.port;

import com.reconengine.ingestion.application.IngestionReport;
import com.reconengine.ingestion.domain.StatementSource;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;

public interface StatementFileStore {

    /** Registers the file; empty if a file with the same content hash was already ingested. */
    OptionalLong register(StatementSource source, String fileName, String sha256, LocalDate businessDate);

    record Quarantined(int lineNo, String raw, String reason) {}

    void quarantine(long fileId, List<Quarantined> lines);

    void complete(long fileId, int total, int accepted, int rejected, int skipped);

    Optional<IngestionReport> find(long fileId);

    List<IngestionReport> list(LocalDate businessDate);

    List<Quarantined> quarantinedLines(long fileId);
}
