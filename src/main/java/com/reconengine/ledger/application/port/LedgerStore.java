package com.reconengine.ledger.application.port;

import com.reconengine.ledger.domain.AccountBalance;
import com.reconengine.ledger.domain.JournalEntry;
import java.util.List;

public interface LedgerStore {

    /** Inserts the entries whose idempotency key is new; returns how many were inserted. */
    int insertNew(List<JournalEntry> entries);

    List<AccountBalance> balances();
}
