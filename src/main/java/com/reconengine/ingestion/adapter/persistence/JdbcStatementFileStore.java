package com.reconengine.ingestion.adapter.persistence;

import com.reconengine.ingestion.application.IngestionReport;
import com.reconengine.ingestion.application.port.StatementFileStore;
import com.reconengine.ingestion.domain.StatementSource;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcStatementFileStore implements StatementFileStore {

    private final JdbcClient jdbc;
    private final JdbcTemplate jdbcTemplate;

    JdbcStatementFileStore(JdbcClient jdbc, JdbcTemplate jdbcTemplate) {
        this.jdbc = jdbc;
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public OptionalLong register(StatementSource source, String fileName, String sha256, LocalDate businessDate) {
        return jdbc.sql("""
                        INSERT INTO statement_files (source, file_name, sha256, business_date)
                        VALUES (?, ?, ?, ?)
                        ON CONFLICT (sha256) DO NOTHING
                        RETURNING id
                        """)
                .params(source.name(), fileName, sha256, businessDate)
                .query(Long.class)
                .optional()
                .map(OptionalLong::of)
                .orElse(OptionalLong.empty());
    }

    @Override
    public void quarantine(long fileId, List<Quarantined> lines) {
        if (lines.isEmpty()) {
            return;
        }
        jdbcTemplate.batchUpdate(
                "INSERT INTO quarantined_lines (file_id, line_no, raw, reason) VALUES (?, ?, ?, ?)",
                lines.stream()
                        .map(l -> new Object[] {fileId, l.lineNo(), l.raw(), l.reason()})
                        .toList());
    }

    @Override
    public void complete(long fileId, int total, int accepted, int rejected, int skipped) {
        jdbc.sql("""
                        UPDATE statement_files
                        SET total_lines = ?, accepted_lines = ?, rejected_lines = ?, skipped_lines = ?
                        WHERE id = ?
                        """).params(total, accepted, rejected, skipped, fileId).update();
    }

    @Override
    public Optional<IngestionReport> find(long fileId) {
        return jdbc.sql("SELECT * FROM statement_files WHERE id = ?")
                .param(fileId)
                .query(JdbcStatementFileStore::map)
                .optional();
    }

    @Override
    public List<IngestionReport> list(LocalDate businessDate) {
        return jdbc.sql("SELECT * FROM statement_files WHERE business_date = ? ORDER BY id")
                .param(businessDate)
                .query(JdbcStatementFileStore::map)
                .list();
    }

    @Override
    public List<Quarantined> quarantinedLines(long fileId) {
        return jdbc.sql("SELECT line_no, raw, reason FROM quarantined_lines WHERE file_id = ? ORDER BY line_no")
                .param(fileId)
                .query((rs, n) -> new Quarantined(rs.getInt("line_no"), rs.getString("raw"), rs.getString("reason")))
                .list();
    }

    private static IngestionReport map(ResultSet rs, int rowNum) throws SQLException {
        return new IngestionReport(
                rs.getLong("id"),
                StatementSource.valueOf(rs.getString("source")),
                rs.getString("file_name"),
                rs.getObject("business_date", LocalDate.class),
                rs.getString("sha256"),
                rs.getInt("total_lines"),
                rs.getInt("accepted_lines"),
                rs.getInt("rejected_lines"),
                rs.getInt("skipped_lines"));
    }
}
