package ua.obs.statement.application;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Service;
import ua.obs.statement.domain.balance.DayBalance;
import ua.obs.statement.domain.operation.AccountOperation;
import ua.obs.statement.domain.storage.StatementStores;
import ua.obs.statement.domain.storage.StorageTier;

/** Records decoded bank facts into one tier. Storage failures propagate so the whole batch is retried. */
@Service
public class StatementIngestion {
    private final StatementStores stores;
    private final StatementPolicyProperties policy;
    private final Clock clock;

    public StatementIngestion(StatementStores stores, StatementPolicyProperties policy, Clock clock) {
        this.stores = stores;
        this.policy = policy;
        this.clock = clock;
    }

    public IngestionReport ingestOperations(StorageTier tier, List<AccountOperation> operations) {
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        Instant latest = now.plus(policy.maxClockSkew());
        List<AccountOperation> accepted = new ArrayList<>(operations.size());
        List<IngestionReport.Rejection> rejected = new ArrayList<>();
        for (int index = 0; index < operations.size(); index++) {
            AccountOperation operation = operations.get(index);
            if (operation.occurredAt().isAfter(latest)) rejected.add(new IngestionReport.Rejection(index, "OCCURRED_AT_IN_FUTURE"));
            else accepted.add(operation);
        }
        if (!accepted.isEmpty()) stores.tier(tier).appendOperations(accepted, now);
        return new IngestionReport(accepted.size(), rejected);
    }

    public IngestionReport ingestBalances(StorageTier tier, List<DayBalance> balances) {
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        Instant latest = now.plus(policy.maxClockSkew());
        LocalDate today = BankDays.dateOf(now);
        List<DayBalance> accepted = new ArrayList<>(balances.size());
        List<IngestionReport.Rejection> rejected = new ArrayList<>();
        for (int index = 0; index < balances.size(); index++) {
            DayBalance balance = balances.get(index);
            if (balance.date().isAfter(today)) rejected.add(new IngestionReport.Rejection(index, "BALANCE_DATE_IN_FUTURE"));
            else if (balance.closedAt().isAfter(latest)) rejected.add(new IngestionReport.Rejection(index, "CLOSED_AT_IN_FUTURE"));
            else accepted.add(balance);
        }
        if (!accepted.isEmpty()) stores.tier(tier).appendBalances(accepted, now);
        return new IngestionReport(accepted.size(), rejected);
    }
}
