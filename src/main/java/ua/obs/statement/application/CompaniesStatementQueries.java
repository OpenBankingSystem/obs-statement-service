package ua.obs.statement.application;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import ua.obs.statement.domain.StatementProblem;
import ua.obs.statement.domain.account.*;
import ua.obs.statement.domain.operation.AccountOperation;
import ua.obs.statement.domain.operation.Direction;
import ua.obs.statement.domain.statement.*;
import ua.obs.statement.domain.storage.*;

/** Money flow over all companies of the caller. Access to every account is decided again on each request. */
@Service
public class CompaniesStatementQueries {
    /** The page also tells which movements are internal and whose account each one is on. */
    public record Page(OperationPage operations, List<CompanyAccounts> companies, Set<String> ownIbans) {
    }
    private record Scope(StatementPeriod period, StorageTier tier, StatementStore store, List<CompanyAccounts> companies, List<StatementAccount> accounts) {
    }
    private final AccountAccess access;
    private final StatementStores stores;
    private final RetentionPolicy retention;
    private final StatementPolicyProperties policy;
    private final Clock clock;

    public CompaniesStatementQueries(AccountAccess access, StatementStores stores, RetentionPolicy retention, StatementPolicyProperties policy, Clock clock) {
        this.access = access; this.stores = stores; this.retention = retention; this.policy = policy; this.clock = clock;
    }

    public CompaniesStatement summary(CustomerActor actor, Set<ClientId> requested, LocalDate from, LocalDate to) {
        Scope scope = scope(actor, requested, from, to);
        List<CompaniesTurnover> rows = scope.accounts().isEmpty() ? List.of() : available(() -> scope.store().turnovers(scope.accounts(), scope.period()));
        List<CompaniesStatement.Company> companies = new ArrayList<>();
        for (CompanyAccounts company : scope.companies()) {
            Set<AccountId> own = company.accounts().stream().map(StatementAccount::id).collect(Collectors.toSet());
            companies.add(new CompaniesStatement.Company(company.client(), company.name(), own.size(),
                    CompaniesStatement.flows(rows.stream().filter(row -> own.contains(row.account())).toList())));
        }
        return new CompaniesStatement(scope.period(), companies, CompaniesStatement.flows(rows));
    }

    public Page operations(CustomerActor actor, Set<ClientId> requested, LocalDate from, LocalDate to, Direction direction, Boolean internal, String pageToken, int size) {
        if (size < 1 || size > StatementQueries.MAX_PAGE_SIZE) throw StatementProblem.invalid("INVALID_PAGE_SIZE");
        Scope scope = scope(actor, requested, from, to);
        Set<String> ibans = scope.accounts().stream().map(StatementAccount::accountNumber).filter(java.util.Objects::nonNull).collect(Collectors.toCollection(HashSet::new));
        // A changed set of accounts would shift the pages, so the token is refused and the reading starts again.
        String fingerprint = OperationCursor.fingerprint(scope.accounts(), scope.period(), direction, internal);
        OperationCursor after = pageToken == null ? null : OperationCursor.decode(pageToken, fingerprint);
        List<AccountOperation> found = scope.accounts().isEmpty() ? List.of()
                : available(() -> scope.store().operations(scope.accounts(), scope.period(), direction, internal, after, size + 1));
        boolean more = found.size() > size;
        List<AccountOperation> part = more ? found.subList(0, size) : found;
        AccountOperation last = more ? part.getLast() : null;
        OperationCursor next = last == null ? null : new OperationCursor(last.bookingDate(), last.occurredAt(), last.account() + "|" + last.bankOperationId(), fingerprint);
        return new Page(new OperationPage(part, next, scope.tier()), scope.companies(), ibans);
    }

    private Scope scope(CustomerActor actor, Set<ClientId> requested, LocalDate from, LocalDate to) {
        if (actor == null) throw new StatementProblem(StatementProblem.Kind.UNAUTHENTICATED, "AUTHENTICATION_REQUIRED");
        LocalDate today = BankDays.dateOf(clock.instant());
        StatementPeriod period = StatementPeriod.of(from, to, today, policy.maxStatementDays());
        List<CompanyAccounts> companies = access.companies(actor, requested);
        if (!requested.isEmpty() && !requested.equals(companies.stream().map(CompanyAccounts::client).collect(Collectors.toSet())))
            throw new StatementProblem(StatementProblem.Kind.FORBIDDEN, "ACCESS_DENIED");
        StorageTier tier = retention.tierFor(period, today);
        return new Scope(period, tier, stores.tier(tier), companies, companies.stream().flatMap(company -> company.accounts().stream()).toList());
    }

    private static <T> T available(Supplier<T> query) {
        try {
            return query.get();
        } catch (StatementStorageUnavailable exception) {
            throw new StatementProblem(StatementProblem.Kind.UNAVAILABLE, "STATEMENT_STORAGE_UNAVAILABLE");
        }
    }
}
