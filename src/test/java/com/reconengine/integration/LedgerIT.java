package com.reconengine.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reconengine.ledger.application.LedgerService;
import com.reconengine.ledger.domain.JournalEntry;
import com.reconengine.ledger.domain.LedgerAccounts;
import com.reconengine.shared.domain.Money;
import com.reconengine.support.IntegrationTest;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.support.TransactionTemplate;

class LedgerIT extends IntegrationTest {

    @Autowired
    LedgerService ledger;

    @Autowired
    TransactionTemplate tx;

    @Test
    void databaseRejectsAnUnbalancedEntryEvenWhenApplicationCodeIsBypassed() {
        assertThatThrownBy(() -> jdbc.update(rawEntry("raw", "('NODAL_BANK', 100), ('SUSPENSE', -99)")))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("unbalanced");
        assertThatThrownBy(() -> jdbc.update(rawEntry("one-leg", "('NODAL_BANK', 100)")))
                .hasMessageContaining("unbalanced");
        assertThat(count("SELECT count(*) FROM journal_entries")).isZero();
    }

    @Test
    void databaseRejectsAnEntryWrittenWithoutItsLegs() {
        assertThatThrownBy(() -> jdbc.update(
                        "INSERT INTO journal_entries (idempotency_key, description, reference_type, reference_id) "
                                + "VALUES ('bare', 'raw sql', 'TEST', '1')"))
                .hasMessageContaining("fewer than two postings");
        assertThat(count("SELECT count(*) FROM journal_entries")).isZero();
    }

    @Test
    void databaseRejectsAPostingToAnAccountThatDoesNotExist() {
        assertThatThrownBy(() -> jdbc.update(rawEntry("typo", "('NODAL_BNAK', 100), ('SUSPENSE', -100)")))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("account_balances");
        assertThat(count("SELECT count(*) FROM postings")).isZero();
    }

    @Test
    void databaseRejectsLegsAddedToAnExistingEntry() {
        tx.executeWithoutResult(status -> ledger.post(entry("e1", 500)));
        long id = count("SELECT id FROM journal_entries WHERE idempotency_key = 'e1'");

        assertThatThrownBy(() -> jdbc.update(
                        "INSERT INTO postings (journal_entry_id, account_code, amount_paise) "
                                + "VALUES (?, 'NODAL_BANK', 7), (?, 'SUSPENSE', -7)",
                        id,
                        id))
                .hasMessageContaining("already has postings");
        assertThat(balance(LedgerAccounts.NODAL_BANK)).isEqualTo(500);
    }

    private static String rawEntry(String key, String legs) {
        return """
                WITH e AS (
                    INSERT INTO journal_entries (idempotency_key, description, reference_type, reference_id)
                    VALUES ('%s', 'raw sql', 'TEST', '1') RETURNING id
                )
                INSERT INTO postings (journal_entry_id, account_code, amount_paise)
                SELECT e.id, l.account, l.amount FROM e, (VALUES %s) AS l(account, amount)
                """.formatted(key, legs);
    }

    @Test
    void ledgerIsAppendOnly() {
        tx.executeWithoutResult(status -> ledger.post(entry("e1", 500)));

        assertThatThrownBy(() -> jdbc.update("UPDATE postings SET amount_paise = 1"))
                .hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM journal_entries")).hasMessageContaining("append-only");
    }

    @Test
    void postingTheSameBusinessEventTwiceHasNoEffect() {
        tx.executeWithoutResult(status -> ledger.post(entry("payment-success:42", 500)));
        tx.executeWithoutResult(status -> ledger.post(List.of(entry("payment-success:42", 500), entry("other", 7))));

        assertThat(count("SELECT count(*) FROM journal_entries")).isEqualTo(2);
        assertThat(balance(LedgerAccounts.NODAL_BANK)).isEqualTo(507);
    }

    @Test
    void concurrentPostingsToAHotAccountKeepExactBalances() throws Exception {
        int threads = 16;
        int perThread = 50;
        List<Callable<Void>> work = new ArrayList<>();
        for (int t = 0; t < threads; t++) {
            int thread = t;
            work.add(() -> {
                for (int i = 0; i < perThread; i++) {
                    String key = "t" + thread + "-" + i;
                    tx.executeWithoutResult(status -> ledger.post(entry(key, 100)));
                }
                return null;
            });
        }
        try (var pool = Executors.newFixedThreadPool(threads)) {
            for (var future : pool.invokeAll(work)) {
                future.get();
            }
        }

        assertThat(balance(LedgerAccounts.NODAL_BANK)).isEqualTo(threads * perThread * 100L);
        assertThat(balance(LedgerAccounts.SUSPENSE)).isEqualTo(-threads * perThread * 100L);
        assertThat(ledger.trialBalance().balanced()).isTrue();
    }

    private long balance(String account) {
        return count("SELECT coalesce(sum(balance_paise), 0) FROM account_balances WHERE account_code = ?", account);
    }

    private static JournalEntry entry(String key, long paise) {
        return JournalEntry.builder(key, "test")
                .debit(LedgerAccounts.NODAL_BANK, Money.ofPaise(paise))
                .credit(LedgerAccounts.SUSPENSE, Money.ofPaise(paise))
                .build();
    }
}
