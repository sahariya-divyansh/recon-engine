package com.reconengine.recon.adapter.persistence;

import com.reconengine.recon.application.ExternalEntry;
import com.reconengine.recon.application.ExternalEntrySink;
import com.reconengine.recon.domain.Source;
import java.io.IOException;
import java.io.StringReader;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import javax.sql.DataSource;
import org.postgresql.PGConnection;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.stereotype.Repository;

/**
 * Loads statement lines with PostgreSQL's COPY protocol, which streams rows without per-row statement
 * overhead and is typically an order of magnitude faster than batched INSERTs. Uses the connection bound
 * to the current transaction, so a failed file rolls back completely.
 */
@Repository
class CopyExternalEntrySink implements ExternalEntrySink {

    private static final String COPY_SQL = """
            COPY recon_entries (business_date, source, file_id, line_no, txn_ref, rrn, amount_paise, payer_vpa, status, txn_at, raw)
            FROM STDIN WITH (FORMAT csv)
            """;

    private final DataSource dataSource;
    private final JdbcTemplate jdbc;

    CopyExternalEntrySink(DataSource dataSource, JdbcTemplate jdbc) {
        this.dataSource = dataSource;
        this.jdbc = jdbc;
    }

    @Override
    public void preparePartition(LocalDate businessDate) {
        jdbc.queryForObject("SELECT ensure_recon_entries_partition(?)", String.class, businessDate);
    }

    @Override
    public void append(long fileId, Source source, LocalDate businessDate, List<ExternalEntry> entries) {
        if (entries.isEmpty()) {
            return;
        }
        StringBuilder csv = new StringBuilder(entries.size() * 160);
        for (ExternalEntry e : entries) {
            csv.append(businessDate)
                    .append(',')
                    .append(source.name())
                    .append(',')
                    .append(fileId)
                    .append(',')
                    .append(e.lineNo())
                    .append(',');
            field(csv, e.txnRef()).append(',');
            field(csv, e.rrn()).append(',');
            csv.append(e.amountPaise()).append(',');
            field(csv, e.payerVpa()).append(',');
            field(csv, e.status()).append(',');
            csv.append(e.txnAt().atOffset(ZoneOffset.UTC)).append(',');
            field(csv, e.raw()).append('\n');
        }
        Connection connection = DataSourceUtils.getConnection(dataSource);
        try {
            connection.unwrap(PGConnection.class).getCopyAPI().copyIn(COPY_SQL, new StringReader(csv.toString()));
        } catch (SQLException | IOException e) {
            throw new DataAccessResourceFailureException("COPY into recon_entries failed", e);
        } finally {
            DataSourceUtils.releaseConnection(connection, dataSource);
        }
    }

    /** CSV-quotes a value; null becomes an unquoted empty field, which COPY reads as NULL. */
    private static StringBuilder field(StringBuilder csv, String value) {
        if (value == null) {
            return csv;
        }
        return csv.append('"').append(value.replace("\"", "\"\"")).append('"');
    }
}
