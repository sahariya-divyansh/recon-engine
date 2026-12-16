package com.reconengine.recon.application.port;

import com.reconengine.recon.domain.GroupSnapshot;
import com.reconengine.recon.domain.MoneyMovement;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;

/**
 * Set-based matching steps. Each is a single SQL statement over the whole day, idempotent, and safe to
 * re-run after a crash.
 */
public interface ReconStore {

    /** Snapshots payments of the date range as INTERNAL entries and refreshes internal legs of open groups. */
    int extractInternal(LocalDate from, LocalDate to);

    /** Groups INTERNAL and NPCI entries by our payment id. */
    int groupByTxnRef(LocalDate upTo);

    /** Copies the switch's RRN onto groups, so bank credits can find them. */
    int assignGroupRrns();

    int linkBankCreditsByRrn(LocalDate upTo);

    /** Links bank credits that carry no RRN by amount, payer and time, only when the best match is unique. */
    int linkBankCreditsFuzzy(LocalDate upTo, Duration window);

    /** Gives every bank credit still unattributed after the settlement window a group of its own. */
    int createOrphanGroups(LocalDate cutoff);

    List<Long> openGroupIds(LocalDate upTo, long afterId, int limit);

    List<GroupSnapshot> loadSnapshots(List<Long> groupIds);

    record GroupUpdate(long groupId, String status, String outcome, MoneyMovement booked) {}

    void updateGroups(List<GroupUpdate> updates);

    void refreshDailySummary();
}
