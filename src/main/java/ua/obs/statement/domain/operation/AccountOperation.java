package ua.obs.statement.domain.operation;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import ua.obs.statement.domain.account.AccountId;
import ua.obs.statement.domain.account.ClientId;
import ua.obs.statement.domain.account.CurrencyCode;

/**
 * A movement the bank posted on an account. Only bank-posted movements enter statements;
 * payment instructions never do. Identity is the bank operation id within the account.
 */
public record AccountOperation(UUID eventId, UUID operationId, ClientId client, AccountId account, String bankOperationId,
                               Direction direction, long amountMinor, CurrencyCode currency, Instant occurredAt,
                               LocalDate bookingDate, LocalDate valueDate, Counterparty counterparty, String purpose,
                               String documentNumber, UUID paymentId, Instant recordedAt) {
    public AccountOperation {
        if (eventId == null || eventId.version() != 7 || eventId.variant() != 2) throw new PostingRejected("INVALID_EVENT_ID");
        if (operationId == null || operationId.variant() != 2) throw new PostingRejected("INVALID_OPERATION_ID");
        if (client == null) throw new PostingRejected("INVALID_CLIENT_ID");
        if (account == null) throw new PostingRejected("INVALID_ACCOUNT_ID");
        if (!Rules.token(bankOperationId, 255)) throw new PostingRejected("INVALID_BANK_OPERATION_ID");
        if (direction == null) throw new PostingRejected("MISSING_DIRECTION");
        if (amountMinor < 1) throw new PostingRejected("INVALID_AMOUNT");
        if (currency == null) throw new PostingRejected("INVALID_CURRENCY");
        if (occurredAt == null || occurredAt.isBefore(Rules.EARLIEST_INSTANT)) throw new PostingRejected("INVALID_OCCURRED_AT");
        occurredAt = occurredAt.truncatedTo(ChronoUnit.MICROS);
        if (!Rules.date(bookingDate)) throw new PostingRejected("INVALID_BOOKING_DATE");
        if (valueDate != null && !Rules.date(valueDate)) throw new PostingRejected("INVALID_VALUE_DATE");
        if (counterparty == null) counterparty = Counterparty.UNKNOWN;
        if (purpose != null && !Rules.text(purpose, 2048)) throw new PostingRejected("INVALID_PURPOSE");
        if (documentNumber != null && !Rules.text(documentNumber, 64)) throw new PostingRejected("INVALID_DOCUMENT_NUMBER");
        if (paymentId != null && paymentId.variant() != 2) throw new PostingRejected("INVALID_PAYMENT_ID");
        if (recordedAt == null || recordedAt.isBefore(Rules.EARLIEST_INSTANT)) throw new PostingRejected("INVALID_RECORDED_AT");
        recordedAt = recordedAt.truncatedTo(ChronoUnit.MICROS);
    }
}
