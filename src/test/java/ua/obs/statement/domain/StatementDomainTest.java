package ua.obs.statement.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigInteger;
import java.time.Instant;
import java.time.LocalDate;
import java.time.Period;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import ua.obs.statement.domain.account.AccountId;
import ua.obs.statement.domain.account.ClientId;
import ua.obs.statement.domain.account.CurrencyCode;
import ua.obs.statement.domain.account.StatementAccount;
import ua.obs.statement.domain.balance.DayBalance;
import ua.obs.statement.domain.operation.AccountOperation;
import ua.obs.statement.domain.operation.Counterparty;
import ua.obs.statement.domain.operation.Direction;
import ua.obs.statement.domain.operation.PostingRejected;
import ua.obs.statement.domain.statement.AccountStatement;
import ua.obs.statement.domain.statement.OperationCursor;
import ua.obs.statement.domain.statement.Reconciliation;
import ua.obs.statement.domain.statement.StatementPeriod;
import ua.obs.statement.domain.statement.StatementStatus;
import ua.obs.statement.domain.statement.StatementTotals;
import ua.obs.statement.domain.statement.Turnover;
import ua.obs.statement.domain.storage.RetentionPolicy;
import ua.obs.statement.domain.storage.StorageTier;
import ua.obs.statement.testsupport.BankEvents;

class StatementDomainTest {
    private static final Instant NOW = Instant.parse("2026-10-11T09:00:00Z");
    private static final LocalDate FROM = LocalDate.of(2026, 10, 5);
    private static final LocalDate TO = LocalDate.of(2026, 10, 6);
    private final StatementAccount account = new StatementAccount(new AccountId(UUID.randomUUID()), new ClientId(UUID.randomUUID()),
            new CurrencyCode("UAH"), "UA713223130000026000999010090", "Main", "Company");
    private final StatementPeriod period = new StatementPeriod(FROM, TO);
    private final StatementTotals totals = new StatementTotals(new Turnover(2, BigInteger.valueOf(5000)), new Turnover(1, BigInteger.valueOf(1500)));

    @Test
    void finalStatementReconcilesBankBalancesWithMovements() {
        Map<LocalDate, DayBalance> balances = new HashMap<>();
        balances.put(FROM, balance(FROM, 10000, 1500, 0));
        balances.put(TO, balance(TO, 8500, 0, 5000));
        AccountStatement statement = AccountStatement.assemble(account, period, totals, balances, StorageTier.HOT);
        assertThat(statement.openingBalanceMinor()).isEqualTo(10000);
        assertThat(statement.closingBalanceMinor()).isEqualTo(13500);
        assertThat(statement.computedClosingBalanceMinor()).isEqualTo(BigInteger.valueOf(13500));
        assertThat(statement.status()).isEqualTo(StatementStatus.FINAL);
        assertThat(statement.reconciliation()).isEqualTo(Reconciliation.RECONCILED);
    }

    @Test
    void missingOrDisagreeingBalancesAreReportedNotHidden() {
        Map<LocalDate, DayBalance> previousOnly = Map.of(FROM.minusDays(1), balance(FROM.minusDays(1), 9000, 0, 1000));
        AccountStatement pending = AccountStatement.assemble(account, period, totals, previousOnly, StorageTier.HOT);
        assertThat(pending.openingBalanceMinor()).isEqualTo(10000);
        assertThat(pending.status()).isEqualTo(StatementStatus.PRELIMINARY);
        assertThat(pending.reconciliation()).isEqualTo(Reconciliation.PENDING_DAY_CLOSE);

        Map<LocalDate, DayBalance> disagreeing = new HashMap<>();
        disagreeing.put(FROM, balance(FROM, 10000, 0, 0));
        disagreeing.put(TO, balance(TO, 10000, 0, 1));
        assertThat(AccountStatement.assemble(account, period, totals, disagreeing, StorageTier.HOT).reconciliation())
                .isEqualTo(Reconciliation.DISCREPANCY);
        assertThat(AccountStatement.assemble(account, period, totals, Map.of(), StorageTier.COLD).reconciliation())
                .isEqualTo(Reconciliation.BALANCES_UNAVAILABLE);

        DayBalance foreign = new DayBalance(BankEvents.uuidV7(NOW), account.client(), account.id(), new CurrencyCode("USD"), FROM, 1, 1, 0, 0, NOW);
        assertThatThrownBy(() -> AccountStatement.assemble(account, period, totals, Map.of(FROM, foreign), StorageTier.HOT))
                .isInstanceOf(StatementProblem.class).extracting("code").isEqualTo("INCONSISTENT_ACCOUNT_DATA");
    }

    @Test
    void bankFactsMustBeInternallyConsistent() {
        assertRejected(() -> new DayBalance(BankEvents.uuidV7(NOW), account.client(), account.id(), account.currency(), FROM,
                100, 101, 0, 0, NOW), "INCONSISTENT_DAY_BALANCE");
        assertRejected(() -> new DayBalance(BankEvents.uuidV7(NOW), account.client(), account.id(), account.currency(), FROM,
                Long.MAX_VALUE, Long.MIN_VALUE, 0, 1, NOW), "INCONSISTENT_DAY_BALANCE");
        assertRejected(() -> operation("b-1", 0), "INVALID_AMOUNT");
        assertRejected(() -> new Counterparty("ua71 3223", null, null), "INVALID_COUNTERPARTY_IBAN");
        assertRejected(() -> new CurrencyCode("XYZ"), "INVALID_CURRENCY");
        assertThat(operation("b|1", 1).occurredAt()).isEqualTo(NOW);
    }

    @Test
    void periodsAreBoundedAndNotInTheFuture() {
        LocalDate today = LocalDate.of(2026, 10, 11);
        assertThat(StatementPeriod.of(today, today, today, 366).days()).isEqualTo(1);
        assertProblem(() -> StatementPeriod.of(today, today.plusDays(1), today, 366), "PERIOD_IN_FUTURE");
        assertProblem(() -> StatementPeriod.of(today.minusDays(366), today, today, 366), "PERIOD_TOO_LONG");
        assertProblem(() -> new StatementPeriod(today, today.minusDays(1)), "INVALID_PERIOD");
    }

    @Test
    void statementsNeedingTheDayBeforeTheHotWindowAreServedFromCold() {
        RetentionPolicy retention = new RetentionPolicy(Period.ofMonths(6));
        LocalDate today = LocalDate.of(2026, 10, 11);
        assertThat(retention.tierFor(new StatementPeriod(LocalDate.of(2026, 4, 13), today), today)).isEqualTo(StorageTier.HOT);
        assertThat(retention.tierFor(new StatementPeriod(LocalDate.of(2026, 4, 12), today), today)).isEqualTo(StorageTier.COLD);
    }

    @Test
    void cursorsKeepArbitraryBankIdsAndAreBoundToTheirScope() {
        String fingerprint = OperationCursor.fingerprint(account.id(), period, Direction.INCOMING);
        OperationCursor cursor = new OperationCursor(FROM, Instant.parse("2026-10-05T10:00:00.000001Z"), "id|with|bars", fingerprint);
        assertThat(OperationCursor.decode(cursor.encode(), fingerprint)).isEqualTo(cursor);
        assertProblem(() -> OperationCursor.decode(cursor.encode(), OperationCursor.fingerprint(account.id(), period, null)), "INVALID_PAGE_TOKEN");
        assertProblem(() -> OperationCursor.decode("%%%", fingerprint), "INVALID_PAGE_TOKEN");
    }

    private AccountOperation operation(String bankId, long amount) {
        return new AccountOperation(BankEvents.uuidV7(NOW), UUID.randomUUID(), account.client(), account.id(), bankId, Direction.INCOMING,
                amount, account.currency(), NOW, FROM, null, Counterparty.UNKNOWN, null, null, null, NOW);
    }

    private DayBalance balance(LocalDate date, long opening, long debit, long credit) {
        return new DayBalance(BankEvents.uuidV7(NOW), account.client(), account.id(), account.currency(), date, opening,
                opening + credit - debit, debit, credit, NOW);
    }

    private static void assertRejected(Runnable action, String code) {
        assertThatThrownBy(action::run).isInstanceOf(PostingRejected.class).extracting("code").isEqualTo(code);
    }

    private static void assertProblem(Runnable action, String code) {
        assertThatThrownBy(action::run).isInstanceOf(StatementProblem.class).extracting("code").isEqualTo(code);
    }
}
