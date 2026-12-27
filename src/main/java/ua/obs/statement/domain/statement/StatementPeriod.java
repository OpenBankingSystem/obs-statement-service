package ua.obs.statement.domain.statement;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import ua.obs.statement.domain.StatementProblem;
import ua.obs.statement.domain.operation.Rules;

/** Inclusive range of bank operational days. */
public record StatementPeriod(LocalDate from, LocalDate to) {
    public StatementPeriod {
        if (!Rules.date(from) || !Rules.date(to) || to.isBefore(from)) throw StatementProblem.invalid("INVALID_PERIOD");
    }

    /** A period may end today (a preliminary statement) but not in the future. */
    public static StatementPeriod of(LocalDate from, LocalDate to, LocalDate today, int maxDays) {
        StatementPeriod period = new StatementPeriod(from, to);
        if (to.isAfter(today)) throw StatementProblem.invalid("PERIOD_IN_FUTURE");
        if (period.days() > maxDays) throw StatementProblem.invalid("PERIOD_TOO_LONG");
        return period;
    }

    public long days() { return ChronoUnit.DAYS.between(from, to) + 1; }
}
