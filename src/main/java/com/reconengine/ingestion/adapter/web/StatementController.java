package com.reconengine.ingestion.adapter.web;

import com.reconengine.ingestion.application.IngestionReport;
import com.reconengine.ingestion.application.IngestionService;
import com.reconengine.ingestion.application.port.StatementFileStore.Quarantined;
import com.reconengine.ingestion.domain.StatementSource;
import java.io.IOException;
import java.io.InputStream;
import java.time.LocalDate;
import java.util.List;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1/statements")
class StatementController {

    private final IngestionService ingestion;

    StatementController(IngestionService ingestion) {
        this.ingestion = ingestion;
    }

    /** Uploads an NPCI report or bank statement. 409 if the identical file was already ingested. */
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    IngestionReport upload(
            @RequestParam StatementSource source,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate businessDate,
            @RequestPart("file") MultipartFile file)
            throws IOException {
        try (InputStream content = file.getInputStream()) {
            return ingestion.ingest(source, file.getOriginalFilename(), businessDate, content);
        }
    }

    @GetMapping
    List<IngestionReport> list(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate businessDate) {
        return ingestion.list(businessDate);
    }

    @GetMapping("/{id}")
    IngestionReport get(@PathVariable long id) {
        return ingestion.get(id);
    }

    @GetMapping("/{id}/quarantine")
    List<Quarantined> quarantine(@PathVariable long id) {
        return ingestion.quarantinedLines(id);
    }
}
