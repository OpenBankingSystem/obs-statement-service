package ua.obs.statement.domain.balance;

import java.math.BigInteger;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import ua.obs.statement.domain.account.AccountId;
import ua.obs.statement.domain.account.ClientId;
import ua.obs.statement.domain.account.CurrencyCode;
import ua.obs.statement.domain.operation.PostingRejected;
import ua.obs.statement.domain.operation.Rules;

/**
 * Balances the bank fixed when closing an operational day. A later close of the same day
 * supersedes an earlier one. The bank's own figures must be internally consistent.
 */
public record DayBalance(UUID eventId, ClientId client, AccountId account, CurrencyCode currency, LocalDate date,
                         long openingMinor, long closingMinor, long debitTurnoverMinor, long creditTurnoverMinor,
                         Instant closedAt) {
    public DayBalance {
        if (eventId == null || eventId.version() != 7 || eventId.variant() != 2) throw new PostingRejected("INVALID_EVENT_ID");
        if (client == null) throw new PostingRejected("INVALID_CLIENT_ID");
        if (account == null) throw new PostingRejected("INVALID_ACCOUNT_ID");
        if (currency == null) throw new PostingRejected("INVALID_CURRENCY");
        if (!Rules.date(date)) throw new PostingRejected("INVALID_BALANCE_DATE");
        if (debitTurnoverMinor < 0 || creditTurnoverMinor < 0) throw new PostingRejected("INVALID_TURNOVER");
        BigInteger expected = BigInteger.valueOf(openingMinor).add(BigInteger.valueOf(creditTurnoverMinor))
                .subtract(BigInteger.valueOf(debitTurnoverMinor));
        if (!expected.equals(BigInteger.valueOf(closingMinor))) throw new PostingRejected("INCONSISTENT_DAY_BALANCE");
        if (closedAt == null || closedAt.isBefore(Rules.EARLIEST_INSTANT)) throw new PostingRejected("INVALID_CLOSED_AT");
        closedAt = closedAt.truncatedTo(ChronoUnit.MICROS);
    }
}
