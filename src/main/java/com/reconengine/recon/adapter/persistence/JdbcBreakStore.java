package com.reconengine.recon.adapter.persistence;

import com.reconengine.recon.application.port.BreakStore;
import com.reconengine.recon.domain.Break;
import com.reconengine.recon.domain.BreakStatus;
import com.reconengine.recon.domain.BreakType;
import com.reconengine.recon.domain.ManualAction;
import com.reconengine.recon.domain.MoneyMovement.FundsLocation;
import com.reconengine.recon.domain.ResolutionAction;
import com.reconengine.recon.domain.ResolutionProposal;
import com.reconengine.recon.domain.Severity;
import com.reconengine.shared.persistence.Sql;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcBreakStore implements BreakStore {

    private final JdbcTemplate jdbcTemplate;
    private final JdbcClient jdbc;

    JdbcBreakStore(JdbcTemplate jdbcTemplate, JdbcClient jdbc) {
        this.jdbcTemplate = jdbcTemplate;
        this.jdbc = jdbc;
    }

    @Override
    public Map<Long, Long> insert(List<Break> breaks) {
        Map<Long, Long> ids = new HashMap<>(breaks.size() * 2);
        if (breaks.isEmpty()) {
            return ids;
        }
        jdbcTemplate.query(
                """
                INSERT INTO breaks (group_id, type, severity, status, resolution_action, amount_paise, funds_location,
                                    txn_ref, rrn, payer_vpa, business_date, detected_at, tat_deadline, resolved_at,
                                    resolution_note)
                SELECT * FROM unnest(?::bigint[], ?::text[], ?::text[], ?::text[], ?::text[], ?::bigint[], ?::text[],
                                     ?::text[], ?::text[], ?::text[], ?::date[], ?::timestamptz[], ?::date[],
                                     ?::timestamptz[], ?::text[])
                RETURNING id, group_id
                """,
                rs -> {
                    ids.put(rs.getLong("group_id"), rs.getLong("id"));
                },
                breaks.stream().mapToLong(Break::groupId).toArray(),
                strings(breaks, b -> b.type().name()),
                strings(breaks, b -> b.severity().name()),
                strings(breaks, b -> b.status().name()),
                strings(breaks, b -> b.resolutionAction().name()),
                breaks.stream().mapToLong(Break::amountPaise).toArray(),
                strings(breaks, b -> b.fundsLocation().name()),
                strings(breaks, Break::txnRef),
                strings(breaks, Break::rrn),
                strings(breaks, Break::payerVpa),
                strings(breaks, b -> b.businessDate().toString()),
                strings(breaks, b -> String.valueOf(Sql.ts(b.detectedAt()))),
                strings(
                        breaks,
                        b -> b.tatDeadline() == null ? null : b.tatDeadline().toString()),
                strings(
                        breaks,
                        b -> b.resolvedAt() == null
                                ? null
                                : Sql.ts(b.resolvedAt()).toString()),
                strings(breaks, Break::resolutionNote));
        return ids;
    }

    @Override
    public Optional<Break> find(long id) {
        return jdbc.sql("SELECT * FROM breaks WHERE id = ?")
                .param(id)
                .query(JdbcBreakStore::map)
                .optional();
    }

    @Override
    public Optional<Break> lock(long id) {
        return jdbc.sql("SELECT * FROM breaks WHERE id = ? FOR UPDATE")
                .param(id)
                .query(JdbcBreakStore::map)
                .optional();
    }

    @Override
    public List<Break> list(BreakStatus status, BreakType type, long afterId, int limit) {
        String statusName = status == null ? null : status.name();
        String typeName = type == null ? null : type.name();
        return jdbc.sql("""
                        SELECT * FROM breaks
                        WHERE (?::text IS NULL OR status = ?)
                          AND (?::text IS NULL OR type = ?)
                          AND id > ?
                        ORDER BY id
                        LIMIT ?
                        """)
                .params(statusName, statusName, typeName, typeName, afterId, limit)
                .query(JdbcBreakStore::map)
                .list();
    }

    @Override
    public void updateStatus(long id, BreakStatus status, Instant resolvedAt, String note) {
        jdbc.sql("""
                        UPDATE breaks
                        SET status = ?, resolved_at = ?, resolution_note = coalesce(?, resolution_note), version = version + 1
                        WHERE id = ?
                        """).params(status.name(), Sql.ts(resolvedAt), note, id).update();
    }

    @Override
    public ResolutionProposal insertProposal(
            long breakId, ManualAction action, String note, String proposedBy, Instant at) {
        return jdbc.sql("""
                        INSERT INTO break_resolutions (break_id, action, note, proposed_by, proposed_at)
                        VALUES (?, ?, ?, ?, ?)
                        RETURNING *
                        """)
                .params(breakId, action.name(), note, proposedBy, Sql.ts(at))
                .query(JdbcBreakStore::mapProposal)
                .single();
    }

    @Override
    public Optional<ResolutionProposal> findPendingProposal(long breakId, long proposalId) {
        return jdbc.sql("""
                        SELECT * FROM break_resolutions
                        WHERE id = ? AND break_id = ? AND decision IS NULL
                        FOR UPDATE
                        """)
                .params(proposalId, breakId)
                .query(JdbcBreakStore::mapProposal)
                .optional();
    }

    @Override
    public void decide(long proposalId, String decision, String decidedBy, Instant at, String note) {
        jdbc.sql("""
                        UPDATE break_resolutions
                        SET decision = ?, decided_by = ?, decided_at = ?, decision_note = ?
                        WHERE id = ? AND decision IS NULL
                        """).params(decision, decidedBy, Sql.ts(at), note, proposalId).update();
    }

    @Override
    public List<ResolutionProposal> proposals(long breakId) {
        return jdbc.sql("SELECT * FROM break_resolutions WHERE break_id = ? ORDER BY id")
                .param(breakId)
                .query(JdbcBreakStore::mapProposal)
                .list();
    }

    @Override
    public List<AuditRecord> history(long breakId) {
        return jdbc.sql("""
                        SELECT table_name, operation, actor, changed_at, old_values::text AS old_values,
                               new_values::text AS new_values
                        FROM audit_log
                        WHERE (table_name = 'breaks' AND row_id = ?::text)
                           OR (table_name = 'break_resolutions'
                               AND row_id IN (SELECT id::text FROM break_resolutions WHERE break_id = ?))
                        ORDER BY id
                        """)
                .params(breakId, breakId)
                .query((rs, n) -> new AuditRecord(
                        rs.getString("table_name"),
                        rs.getString("operation"),
                        rs.getString("actor"),
                        Sql.instant(rs, "changed_at"),
                        rs.getString("old_values"),
                        rs.getString("new_values")))
                .list();
    }

    private static String[] strings(List<Break> breaks, Function<Break, String> field) {
        return breaks.stream().map(field).toArray(String[]::new);
    }

    private static Break map(ResultSet rs, int rowNum) throws SQLException {
        return new Break(
                rs.getLong("id"),
                rs.getLong("group_id"),
                BreakType.valueOf(rs.getString("type")),
                Severity.valueOf(rs.getString("severity")),
                BreakStatus.valueOf(rs.getString("status")),
                ResolutionAction.valueOf(rs.getString("resolution_action")),
                rs.getLong("amount_paise"),
                FundsLocation.valueOf(rs.getString("funds_location")),
                rs.getString("txn_ref"),
                rs.getString("rrn"),
                rs.getString("payer_vpa"),
                rs.getObject("business_date", LocalDate.class),
                Sql.instant(rs, "detected_at"),
                rs.getObject("tat_deadline", LocalDate.class),
                Sql.instant(rs, "resolved_at"),
                rs.getString("resolution_note"));
    }

    private static ResolutionProposal mapProposal(ResultSet rs, int rowNum) throws SQLException {
        return new ResolutionProposal(
                rs.getLong("id"),
                rs.getLong("break_id"),
                ManualAction.valueOf(rs.getString("action")),
                rs.getString("note"),
                rs.getString("proposed_by"),
                Sql.instant(rs, "proposed_at"),
                rs.getString("decision"),
                rs.getString("decided_by"),
                Sql.instant(rs, "decided_at"),
                rs.getString("decision_note"));
    }
}
