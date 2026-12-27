package ua.obs.statement.testsupport;

import com.google.protobuf.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import ua.obs.statement.integration.accountwire.AccountDayBalanceEvent;
import ua.obs.statement.integration.paymentwire.AccountOperationEvent;
import ua.obs.statement.integration.paymentwire.PostedDirection;

/** Contract-shaped bank facts for tests. */
public final class BankEvents {
    private BankEvents() {}

    public static UUID uuidV7(Instant at) {
        long random = UUID.randomUUID().getLeastSignificantBits();
        long most = (at.toEpochMilli() << 16) | 0x7000L | (random >>> 52 & 0x0FFFL);
        long least = (random & 0x3FFFFFFFFFFFFFFFL) | 0x8000000000000000L;
        return new UUID(most, least);
    }

    public static Timestamp timestamp(Instant value) {
        return Timestamp.newBuilder().setSeconds(value.getEpochSecond()).setNanos(value.getNano()).build();
    }

    public static AccountOperationEvent.Builder operation(UUID client, UUID account, String bankId, boolean incoming, long amount,
                                                          LocalDate bookingDate, Instant occurredAt) {
        return AccountOperationEvent.newBuilder().setSchemaVersion(1).setEventId(uuidV7(occurredAt).toString())
                .setOperationId(UUID.randomUUID().toString()).setClientId(client.toString()).setAccountId(account.toString())
                .setBankOperationId(bankId)
                .setDirection(incoming ? PostedDirection.POSTED_DIRECTION_INCOMING : PostedDirection.POSTED_DIRECTION_OUTGOING)
                .setAmountMinor(amount).setCurrency("UAH").setOccurredAt(timestamp(occurredAt)).setBookingDate(bookingDate.toString())
                .setCounterpartyIban("UA713223130000026000999010090").setCounterpartyName("ТОВ \"Контрагент\"")
                .setCounterpartyTaxId("12345678").setPurpose("Оплата за договором № 1").setDocumentNumber("D-" + bankId)
                .setRecordedAt(timestamp(occurredAt.plusSeconds(1)));
    }

    public static AccountDayBalanceEvent.Builder balance(UUID client, UUID account, LocalDate date, long opening, long debit, long credit,
                                                         Instant closedAt) {
        return AccountDayBalanceEvent.newBuilder().setSchemaVersion(1).setEventId(uuidV7(closedAt).toString())
                .setClientId(client.toString()).setAccountId(account.toString()).setCurrency("UAH").setBalanceDate(date.toString())
                .setOpeningBalanceMinor(opening).setDebitTurnoverMinor(debit).setCreditTurnoverMinor(credit)
                .setClosingBalanceMinor(opening + credit - debit).setClosedAt(timestamp(closedAt));
    }
}
