package com.reconengine.ledger.application;

import com.reconengine.ledger.application.port.LedgerStore;
import com.reconengine.ledger.domain.AccountBalance;
import com.reconengine.ledger.domain.JournalEntry;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class LedgerService {

    private final LedgerStore store;

    public LedgerService(LedgerStore store) {
        this.store = store;
    }

    /**
     * Records entries as part of the caller's transaction, so money movement and the state change that
     * caused it commit or roll back together. Already-recorded entries are ignored.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public int post(List<JournalEntry> entries) {
        return entries.isEmpty() ? 0 : store.insertNew(entries);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public boolean post(JournalEntry entry) {
        return store.insertNew(List.of(entry)) == 1;
    }

    @Transactional(readOnly = true)
    public TrialBalance trialBalance() {
        List<AccountBalance> balances = store.balances();
        long total = balances.stream().mapToLong(AccountBalance::balancePaise).sum();
        return new TrialBalance(balances, total);
    }

    /** All balances plus their sum, which double-entry bookkeeping guarantees is zero. */
    public record TrialBalance(List<AccountBalance> accounts, long totalPaise) {

        public boolean balanced() {
            return totalPaise == 0;
        }
    }
}
