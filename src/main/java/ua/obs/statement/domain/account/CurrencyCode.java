package ua.obs.statement.domain.account;

import java.util.Currency;
import ua.obs.statement.domain.operation.PostingRejected;

/** ISO 4217 alphabetic code; amounts stay in its minor units. */
public record CurrencyCode(String value) {
    public CurrencyCode {
        if (value == null || !value.matches("[A-Z]{3}")) throw new PostingRejected("INVALID_CURRENCY");
        try {
            Currency.getInstance(value);
        } catch (IllegalArgumentException exception) {
            throw new PostingRejected("INVALID_CURRENCY");
        }
    }

    public int fractionDigits() { return Math.max(0, Currency.getInstance(value).getDefaultFractionDigits()); }

    @Override public String toString() { return value; }
}
