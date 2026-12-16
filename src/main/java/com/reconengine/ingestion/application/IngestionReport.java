package com.reconengine.ingestion.application;

import com.reconengine.ingestion.domain.StatementSource;
import java.time.LocalDate;

public record IngestionReport(
        long fileId,
        StatementSource source,
        String fileName,
        LocalDate businessDate,
        String sha256,
        int totalLines,
        int acceptedLines,
        int rejectedLines,
        int skippedLines) {}
