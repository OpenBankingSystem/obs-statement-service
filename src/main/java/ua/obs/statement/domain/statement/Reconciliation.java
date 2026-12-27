package ua.obs.statement.domain.statement;

/**
 * RECONCILED: opening + credit - debit equals the bank's closing balance.
 * DISCREPANCY: it does not; the statement must not be treated as final evidence.
 * PENDING_DAY_CLOSE: the opening is known but the last day is not closed yet.
 * BALANCES_UNAVAILABLE: no bank balance for the start of the period.
 */
public enum Reconciliation { RECONCILED, DISCREPANCY, PENDING_DAY_CLOSE, BALANCES_UNAVAILABLE }
