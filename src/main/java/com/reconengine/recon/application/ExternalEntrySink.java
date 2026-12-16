package com.reconengine.recon.application;

import com.reconengine.recon.domain.Source;
import java.time.LocalDate;
import java.util.List;

/** Entry point for ingestion: bulk-loads external records into the matching store. */
public interface ExternalEntrySink {

    /** Creates the storage partition for the business date if it does not exist yet. */
    void preparePartition(LocalDate businessDate);

    /** Bulk-loads entries in the caller's transaction. */
    void append(long fileId, Source source, LocalDate businessDate, List<ExternalEntry> entries);
}
