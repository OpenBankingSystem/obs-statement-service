package ua.obs.statement.domain.statement;

/** FINAL once the bank closed the last day of the period; until then movements may still arrive. */
public enum StatementStatus { FINAL, PRELIMINARY }
