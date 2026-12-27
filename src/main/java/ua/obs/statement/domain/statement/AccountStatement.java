package ua.obs.statement.domain.statement;

import java.math.BigInteger;
import java.time.LocalDate;
import java.util.Map;
import ua.obs.statement.domain.StatementProblem;
import ua.obs.statement.domain.account.StatementAccount;
import ua.obs.statement.domain.balance.DayBalance;
import ua.obs.statement.domain.storage.StorageTier;

/**
 * Statement header for one account and period. Balances come only from the bank's day
 * closes; turnovers come from bank-posted movements. The computed closing balance is
 * checked against the bank's figure instead of replacing it.
 */
public record AccountStatement(StatementAccount account, StatementPeriod period, Long openingBalanceMinor,
                               Long closingBalanceMinor, BigInteger computedClosingBalanceMinor, StatementTotals totals,
                               StatementStatus status, Reconciliation reconciliation, StorageTier tier) {

    public static AccountStatement assemble(StatementAccount account, StatementPeriod period, StatementTotals totals,
                                            Map<LocalDate, DayBalance> balances, StorageTier tier) {
        for (DayBalance balance : balances.values()) {
            if (!balance.account().equals(account.id()) || !balance.client().equals(account.client())
                    || !balance.currency().equals(account.currency()))
                throw new StatementProblem(StatementProblem.Kind.UNAVAILABLE, "INCONSISTENT_ACCOUNT_DATA");
        }
        DayBalance first = balances.get(period.from());
        DayBalance previous = balances.get(period.from().minusDays(1));
        DayBalance last = balances.get(period.to());
        Long opening = first != null ? Long.valueOf(first.openingMinor()) : previous != null ? Long.valueOf(previous.closingMinor()) : null;
        Long closing = last == null ? null : last.closingMinor();
        BigInteger computed = opening == null ? null
                : BigInteger.valueOf(opening).add(totals.credit().amountMinor()).subtract(totals.debit().amountMinor());
        Reconciliation reconciliation;
        if (opening == null) reconciliation = Reconciliation.BALANCES_UNAVAILABLE;
        else if (closing == null) reconciliation = Reconciliation.PENDING_DAY_CLOSE;
        else if (computed.equals(BigInteger.valueOf(closing))) reconciliation = Reconciliation.RECONCILED;
        else reconciliation = Reconciliation.DISCREPANCY;
        return new AccountStatement(account, period, opening, closing, computed, totals,
                closing == null ? StatementStatus.PRELIMINARY : StatementStatus.FINAL, reconciliation, tier);
    }
}
