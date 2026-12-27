package ua.obs.statement.domain.storage;

import java.time.LocalDate;
import java.time.Period;
import ua.obs.statement.domain.statement.StatementPeriod;

/**
 * Both tiers receive every bank fact independently; hot expires days older than its
 * retention. A statement also reads the closing balance of the day before its period, so
 * it is served by cold when that day reaches beyond the hot window minus one day of safety.
 */
public record RetentionPolicy(Period hotRetention) {
    public RetentionPolicy {
        if (hotRetention == null || hotRetention.isNegative() || hotRetention.isZero())
            throw new IllegalArgumentException("Hot retention must be positive");
    }

    public StorageTier tierFor(StatementPeriod period, LocalDate today) {
        LocalDate hotHorizon = today.minus(hotRetention).plusDays(1);
        return period.from().minusDays(1).isBefore(hotHorizon) ? StorageTier.COLD : StorageTier.HOT;
    }
}
