package ua.obs.statement.interfaces.wire;

import com.google.protobuf.Timestamp;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.UUID;
import ua.obs.statement.application.BankDays;
import ua.obs.statement.domain.account.AccountId;
import ua.obs.statement.domain.account.ClientId;
import ua.obs.statement.domain.account.CurrencyCode;
import ua.obs.statement.domain.balance.DayBalance;
import ua.obs.statement.domain.operation.AccountOperation;
import ua.obs.statement.domain.operation.Counterparty;
import ua.obs.statement.domain.operation.Direction;
import ua.obs.statement.domain.operation.PostingRejected;
import ua.obs.statement.domain.operation.Rules;
import ua.obs.statement.integration.accountwire.AccountDayBalanceEvent;
import ua.obs.statement.integration.paymentwire.AccountOperationEvent;

/** Translation of the consumed Kafka contracts into the statement model. */
public final class StatementProtoMapper {
    public static final int SCHEMA_VERSION = 1;
    private static final long MIN_SECONDS = -62135596800L;
    private static final long MAX_SECONDS = 253402300799L;

    private StatementProtoMapper() {}

    public static AccountOperation operation(AccountOperationEvent event) {
        if (event.getSchemaVersion() != SCHEMA_VERSION) throw new PostingRejected("UNSUPPORTED_SCHEMA_VERSION");
        if (!event.hasOccurredAt()) throw new PostingRejected("INVALID_OCCURRED_AT");
        if (!event.hasRecordedAt()) throw new PostingRejected("INVALID_RECORDED_AT");
        Instant occurredAt = instant(event.getOccurredAt(), "INVALID_OCCURRED_AT");
        Direction direction = switch (event.getDirection()) {
            case POSTED_DIRECTION_INCOMING -> Direction.INCOMING;
            case POSTED_DIRECTION_OUTGOING -> Direction.OUTGOING;
            case POSTED_DIRECTION_UNSPECIFIED, UNRECOGNIZED -> throw new PostingRejected("MISSING_DIRECTION");
        };
        return new AccountOperation(uuid(event.getEventId(), "INVALID_EVENT_ID"), uuid(event.getOperationId(), "INVALID_OPERATION_ID"),
                ClientId.parse(event.getClientId()), AccountId.parse(event.getAccountId()), event.getBankOperationId(), direction,
                event.getAmountMinor(), new CurrencyCode(event.getCurrency()), occurredAt,
                event.hasBookingDate() ? date(event.getBookingDate(), "INVALID_BOOKING_DATE") : BankDays.dateOf(occurredAt),
                event.hasValueDate() ? date(event.getValueDate(), "INVALID_VALUE_DATE") : null,
                new Counterparty(event.hasCounterpartyIban() ? event.getCounterpartyIban() : null,
                        event.hasCounterpartyName() ? event.getCounterpartyName() : null,
                        event.hasCounterpartyTaxId() ? event.getCounterpartyTaxId() : null),
                event.hasPurpose() ? event.getPurpose() : null, event.hasDocumentNumber() ? event.getDocumentNumber() : null,
                event.hasPaymentId() ? uuid(event.getPaymentId(), "INVALID_PAYMENT_ID") : null,
                instant(event.getRecordedAt(), "INVALID_RECORDED_AT"));
    }

    public static DayBalance balance(AccountDayBalanceEvent event) {
        if (event.getSchemaVersion() != SCHEMA_VERSION) throw new PostingRejected("UNSUPPORTED_SCHEMA_VERSION");
        if (!event.hasClosedAt()) throw new PostingRejected("INVALID_CLOSED_AT");
        return new DayBalance(uuid(event.getEventId(), "INVALID_EVENT_ID"), ClientId.parse(event.getClientId()),
                AccountId.parse(event.getAccountId()), new CurrencyCode(event.getCurrency()),
                date(event.getBalanceDate(), "INVALID_BALANCE_DATE"), event.getOpeningBalanceMinor(), event.getClosingBalanceMinor(),
                event.getDebitTurnoverMinor(), event.getCreditTurnoverMinor(), instant(event.getClosedAt(), "INVALID_CLOSED_AT"));
    }

    private static UUID uuid(String value, String code) {
        UUID parsed = Rules.canonicalUuid(value);
        if (parsed == null) throw new PostingRejected(code);
        return parsed;
    }

    private static LocalDate date(String value, String code) {
        if (value == null || value.length() != 10) throw new PostingRejected(code);
        try {
            return LocalDate.parse(value, DateTimeFormatter.ISO_LOCAL_DATE);
        } catch (DateTimeException exception) {
            throw new PostingRejected(code);
        }
    }

    private static Instant instant(Timestamp value, String code) {
        if (value.getSeconds() < MIN_SECONDS || value.getSeconds() > MAX_SECONDS || value.getNanos() < 0 || value.getNanos() > 999_999_999)
            throw new PostingRejected(code);
        return Instant.ofEpochSecond(value.getSeconds(), value.getNanos());
    }
}
