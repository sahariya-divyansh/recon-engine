package com.reconengine.ledger.adapter.persistence;

import com.reconengine.ledger.application.port.LedgerStore;
import com.reconengine.ledger.domain.AccountBalance;
import com.reconengine.ledger.domain.JournalEntry;
import com.reconengine.ledger.domain.Posting;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Writes a whole batch of journal entries in one statement, whatever the batch size: entries and their
 * legs are passed as parallel arrays and inserted by a data-modifying CTE. One statement means one round
 * trip, and the statement-level ledger triggers validate and aggregate the whole batch at once.
 */
@Repository
class JdbcLedgerStore implements LedgerStore {

    private final JdbcTemplate jdbc;

    JdbcLedgerStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public int insertNew(List<JournalEntry> entries) {
        // Keyed by idempotency key: a key repeated within one batch is posted once.
        Map<String, JournalEntry> byKey = new LinkedHashMap<>(entries.size() * 2);
        int legCount = 0;
        for (JournalEntry entry : entries) {
            if (byKey.putIfAbsent(entry.idempotencyKey(), entry) == null) {
                legCount += entry.postings().size();
            }
        }
        int size = byKey.size();
        String[] keys = new String[size];
        String[] descriptions = new String[size];
        String[] referenceTypes = new String[size];
        String[] referenceIds = new String[size];
        String[] legKeys = new String[legCount];
        String[] accounts = new String[legCount];
        long[] amounts = new long[legCount];
        int i = 0;
        int leg = 0;
        for (JournalEntry entry : byKey.values()) {
            keys[i] = entry.idempotencyKey();
            descriptions[i] = entry.description();
            referenceTypes[i] = entry.referenceType();
            referenceIds[i] = entry.referenceId();
            i++;
            for (Posting posting : entry.postings()) {
                legKeys[leg] = entry.idempotencyKey();
                accounts[leg] = posting.accountCode();
                amounts[leg] = posting.amountPaise();
                leg++;
            }
        }

        // One statement writes the entries and their legs, which is what the ledger triggers require.
        // Legs are joined to the entries this statement actually inserted, so a replayed key writes nothing.
        Integer inserted = jdbc.queryForObject(
                """
                WITH entries AS (
                    INSERT INTO journal_entries (idempotency_key, description, reference_type, reference_id)
                    SELECT * FROM unnest(?::text[], ?::text[], ?::text[], ?::text[])
                    ON CONFLICT (idempotency_key) DO NOTHING
                    RETURNING id, idempotency_key
                ), legs AS (
                    INSERT INTO postings (journal_entry_id, account_code, amount_paise)
                    SELECT e.id, l.account_code, l.amount_paise
                    FROM unnest(?::text[], ?::text[], ?::bigint[]) AS l(idempotency_key, account_code, amount_paise)
                    JOIN entries e USING (idempotency_key)
                )
                SELECT count(*) FROM entries
                """, Integer.class, keys, descriptions, referenceTypes, referenceIds, legKeys, accounts, amounts);
        return inserted == null ? 0 : inserted;
    }

    @Override
    public List<AccountBalance> balances() {
        return jdbc.query(
                """
                SELECT a.code, a.type, coalesce(b.balance_paise, 0) AS balance_paise
                FROM ledger_accounts a
                LEFT JOIN account_balances b ON b.account_code = a.code
                ORDER BY a.code
                """,
                (rs, n) -> new AccountBalance(rs.getString("code"), rs.getString("type"), rs.getLong("balance_paise")));
    }
}
