package ua.obs.statement.domain.storage;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import ua.obs.statement.domain.account.StatementAccount;
import ua.obs.statement.domain.balance.DayBalance;
import ua.obs.statement.domain.operation.AccountOperation;
import ua.obs.statement.domain.operation.Direction;
import ua.obs.statement.domain.statement.CompaniesTurnover;
import ua.obs.statement.domain.statement.OperationCursor;
import ua.obs.statement.domain.statement.StatementPeriod;
import ua.obs.statement.domain.statement.StatementTotals;

/**
 * Statement read model of one tier. Appends are idempotent: a repeated bank operation id
 * does not create a second movement, and the latest close of a day wins. Implementations
 * throw {@link StatementStorageUnavailable} on failure.
 */
public interface StatementStore {
    void appendOperations(List<AccountOperation> operations, Instant receivedAt);

    void appendBalances(List<DayBalance> balances, Instant receivedAt);

    StatementTotals totals(StatementAccount account, StatementPeriod period);

    Map<LocalDate, DayBalance> balances(StatementAccount account, Collection<LocalDate> dates);

    /** Statement order, strictly after the cursor when present; direction null means both. */
    List<AccountOperation> operations(StatementAccount account, StatementPeriod period, Direction direction,
                                      OperationCursor after, int limit);

    /** Movements of all accounts, split by whether the counterparty is one of them. */
    List<CompaniesTurnover> turnovers(List<StatementAccount> accounts, StatementPeriod period);

    /**
     * Movements of all accounts in one order. The bank operation id is unique only within an account, so the cursor's last
     * part is "account|bank operation id". internal null means both kinds.
     */
    List<AccountOperation> operations(List<StatementAccount> accounts, StatementPeriod period, Direction direction, Boolean internal,
                                      OperationCursor after, int limit);

    /** Streams the whole period in statement order without materializing it. */
    void forEachOperation(StatementAccount account, StatementPeriod period, Consumer<AccountOperation> sink);
}
