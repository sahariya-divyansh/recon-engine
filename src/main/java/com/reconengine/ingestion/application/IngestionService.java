package com.reconengine.ingestion.application;

import com.reconengine.ingestion.application.port.StatementFileStore;
import com.reconengine.ingestion.application.port.StatementFileStore.Quarantined;
import com.reconengine.ingestion.domain.LineParser;
import com.reconengine.ingestion.domain.ParsedLine;
import com.reconengine.ingestion.domain.StatementSource;
import com.reconengine.recon.application.ExternalEntry;
import com.reconengine.recon.application.ExternalEntrySink;
import com.reconengine.recon.domain.Source;
import com.reconengine.shared.domain.Hashing;
import com.reconengine.shared.error.ConflictException;
import com.reconengine.shared.error.NotFoundException;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Ingests NPCI reports and bank statements. The upload is spooled to disk while its SHA-256 is computed,
 * so a re-delivered file is rejected before any parsing. Lines are then streamed: valid ones are bulk
 * loaded in chunks, invalid ones are quarantined with a reason, and the whole file commits atomically.
 * Memory use is bounded by the chunk size, not the file size.
 */
@Service
public class IngestionService {

    private static final int CHUNK = 10_000;

    private final StatementFileStore files;
    private final ExternalEntrySink sink;
    private final TransactionTemplate tx;
    private final MeterRegistry meters;

    public IngestionService(
            StatementFileStore files, ExternalEntrySink sink, TransactionTemplate tx, MeterRegistry meters) {
        this.files = files;
        this.sink = sink;
        this.tx = tx;
        this.meters = meters;
    }

    public IngestionReport ingest(
            StatementSource source, String fileName, LocalDate businessDate, InputStream content) {
        Path spool = null;
        try {
            spool = Files.createTempFile("statement-", ".csv");
            MessageDigest digest = Hashing.sha256();
            try (InputStream in = new DigestInputStream(content, digest)) {
                Files.copy(in, spool, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
            String sha256 = Hashing.hex(digest.digest());
            Path file = spool;
            IngestionReport report = tx.execute(status -> load(source, fileName, businessDate, sha256, file));
            meters.counter("ingestion.lines", "source", source.name(), "result", "accepted")
                    .increment(report.acceptedLines());
            meters.counter("ingestion.lines", "source", source.name(), "result", "rejected")
                    .increment(report.rejectedLines());
            return report;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            if (spool != null) {
                spool.toFile().delete();
            }
        }
    }

    public IngestionReport get(long fileId) {
        return files.find(fileId).orElseThrow(() -> new NotFoundException("Statement file", fileId));
    }

    public List<IngestionReport> list(LocalDate businessDate) {
        return files.list(businessDate);
    }

    public List<Quarantined> quarantinedLines(long fileId) {
        get(fileId);
        return files.quarantinedLines(fileId);
    }

    private IngestionReport load(
            StatementSource source, String fileName, LocalDate businessDate, String sha256, Path file) {
        long fileId = files.register(source, fileName, sha256, businessDate)
                .orElseThrow(() -> new ConflictException("This file was already ingested (sha256 " + sha256 + ")"));
        sink.preparePartition(businessDate);
        LineParser parser = LineParser.forSource(source);
        Source entrySource = Source.valueOf(source.name());

        int total = 0;
        int accepted = 0;
        int rejected = 0;
        int skipped = 0;
        List<ExternalEntry> chunk = new ArrayList<>(CHUNK);
        List<Quarantined> quarantine = new ArrayList<>();
        try (BufferedReader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            String header = reader.readLine();
            if (header == null || !header.strip().equalsIgnoreCase(parser.expectedHeader())) {
                throw new IllegalArgumentException("Unexpected header; expected: " + parser.expectedHeader());
            }
            String line;
            int lineNo = 1;
            while ((line = reader.readLine()) != null) {
                lineNo++;
                if (line.isBlank()) {
                    continue;
                }
                total++;
                switch (parser.parse(line)) {
                    case ParsedLine.Accepted a -> {
                        accepted++;
                        chunk.add(new ExternalEntry(
                                lineNo,
                                a.txnRef(),
                                a.rrn(),
                                a.amountPaise(),
                                a.payerVpa(),
                                a.status(),
                                a.txnAt(),
                                line));
                        if (chunk.size() == CHUNK) {
                            sink.append(fileId, entrySource, businessDate, chunk);
                            chunk.clear();
                        }
                    }
                    case ParsedLine.Rejected r -> {
                        rejected++;
                        quarantine.add(new Quarantined(lineNo, line, r.reason()));
                        if (quarantine.size() == CHUNK) {
                            files.quarantine(fileId, quarantine);
                            quarantine.clear();
                        }
                    }
                    case ParsedLine.Skipped s -> skipped++;
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        sink.append(fileId, entrySource, businessDate, chunk);
        files.quarantine(fileId, quarantine);
        files.complete(fileId, total, accepted, rejected, skipped);
        return new IngestionReport(fileId, source, fileName, businessDate, sha256, total, accepted, rejected, skipped);
    }
}
