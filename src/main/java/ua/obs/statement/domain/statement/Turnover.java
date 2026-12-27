package ua.obs.statement.domain.statement;

import java.math.BigInteger;

/** Count and exact sum of movements in one direction. */
public record Turnover(long count, BigInteger amountMinor) {
    public static final Turnover NONE = new Turnover(0, BigInteger.ZERO);

    public Turnover {
        if (count < 0 || amountMinor == null || amountMinor.signum() < 0 || (count == 0) != (amountMinor.signum() == 0))
            throw new IllegalArgumentException("Inconsistent turnover");
    }
}
