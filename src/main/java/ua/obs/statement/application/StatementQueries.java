package ua.obs.statement.application;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.springframework.stereotype.Service;
import ua.obs.statement.domain.StatementProblem;
import ua.obs.statement.domain.account.AccountAccess;
import ua.obs.statement.domain.account.AccountId;
import ua.obs.statement.domain.account.CustomerActor;
import ua.obs.statement.domain.account.StatementAccount;
import ua.obs.statement.domain.balance.DayBalance;
import ua.obs.statement.domain.operation.AccountOperation;
import ua.obs.statement.domain.operation.Direction;
import ua.obs.statement.domain.statement.AccountStatement;
import ua.obs.statement.domain.statement.OperationCursor;
import ua.obs.statement.domain.statement.OperationPage;
import ua.obs.statement.domain.statement.StatementPeriod;
import ua.obs.statement.domain.statement.StatementTotals;
import ua.obs.statement.domain.storage.RetentionPolicy;
import ua.obs.statement.domain.storage.StatementStorageUnavailable;
import ua.obs.statement.domain.storage.StatementStore;
import ua.obs.statement.domain.storage.StatementStores;
import ua.obs.statement.domain.storage.StorageTier;

/**
 * Customer statements served from this service's read model; the bank is not called per
 * request. Every read re-checks the caller's current access to the account.
 */
@Service
public class StatementQueries {
    public static final int DEFAULT_PAGE_SIZE = 50;
    public static final int MAX_PAGE_SIZE = 500;

    private final AccountAccess access;
    private final StatementStores stores;
    private final RetentionPolicy retention;
    private final StatementPolicyProperties policy;
    private final Clock clock;

    public StatementQueries(AccountAccess access, StatementStores stores, RetentionPolicy retention,
                            StatementPolicyProperties policy, Clock clock) {
        this.access = access;
        this.stores = stores;
        this.retention = retention;
        this.policy = policy;
        this.clock = clock;
    }

    public AccountStatement statement(CustomerActor actor, AccountId accountId, LocalDate from, LocalDate to) {
        Scope scope = scope(actor, accountId, from, to);
        return assemble(scope);
    }

    public OperationPage operations(CustomerActor actor, AccountId accountId, LocalDate from, LocalDate to,
                                    Direction direction, String pageToken, int size) {
        if (size < 1 || size > MAX_PAGE_SIZE) throw StatementProblem.invalid("INVALID_PAGE_SIZE");
        Scope scope = scope(actor, accountId, from, to);
        String fingerprint = OperationCursor.fingerprint(scope.account().id(), scope.period(), direction);
        OperationCursor after = pageToken == null ? null : OperationCursor.decode(pageToken, fingerprint);
        List<AccountOperation> found = available(() -> scope.store().operations(scope.account(), scope.period(), direction, after, size + 1));
        boolean more = found.size() > size;
        List<AccountOperation> operations = more ? found.subList(0, size) : found;
        OperationCursor next = null;
        if (more) {
            AccountOperation last = operations.getLast();
            next = new OperationCursor(last.bookingDate(), last.occurredAt(), last.bankOperationId(), fingerprint);
        }
        return new OperationPage(operations, next, scope.tier());
    }

    /** Header and balances are resolved before streaming starts, so access and storage errors surface first. */
    public StatementExport export(CustomerActor actor, AccountId accountId, LocalDate from, LocalDate to) {
        Scope scope = scope(actor, accountId, from, to);
        AccountStatement statement = assemble(scope);
        return new StatementExport(statement, sink -> scope.store().forEachOperation(scope.account(), scope.period(), sink));
    }

    private AccountStatement assemble(Scope scope) {
        StatementTotals totals = available(() -> scope.store().totals(scope.account(), scope.period()));
        Map<LocalDate, DayBalance> balances = available(() -> scope.store().balances(scope.account(),
                List.of(scope.period().from().minusDays(1), scope.period().from(), scope.period().to())));
        return AccountStatement.assemble(scope.account(), scope.period(), totals, balances, scope.tier());
    }

    private Scope scope(CustomerActor actor, AccountId accountId, LocalDate from, LocalDate to) {
        if (actor == null) throw new StatementProblem(StatementProblem.Kind.UNAUTHENTICATED, "AUTHENTICATION_REQUIRED");
        if (accountId == null) throw StatementProblem.invalid("INVALID_ACCOUNT_ID");
        LocalDate today = BankDays.dateOf(clock.instant());
        StatementPeriod period = StatementPeriod.of(from, to, today, policy.maxStatementDays());
        StatementAccount account = access.requireStatementAccess(actor, accountId);
        if (account == null || !account.id().equals(accountId) || !account.client().equals(actor.client()))
            throw new StatementProblem(StatementProblem.Kind.FORBIDDEN, "ACCOUNT_DENIED");
        StorageTier tier = retention.tierFor(period, today);
        return new Scope(account, period, tier, stores.tier(tier));
    }

    private static <T> T available(Supplier<T> query) {
        try {
            return query.get();
        } catch (StatementStorageUnavailable exception) {
            throw new StatementProblem(StatementProblem.Kind.UNAVAILABLE, "STATEMENT_STORAGE_UNAVAILABLE");
        }
    }

    private record Scope(StatementAccount account, StatementPeriod period, StorageTier tier, StatementStore store) {}
}
