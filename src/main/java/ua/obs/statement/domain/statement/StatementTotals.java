package ua.obs.statement.domain.statement;

/** Credit = incoming movements, debit = outgoing movements. */
public record StatementTotals(Turnover credit, Turnover debit) {
    public StatementTotals {
        if (credit == null || debit == null) throw new IllegalArgumentException("Incomplete totals");
    }
}
