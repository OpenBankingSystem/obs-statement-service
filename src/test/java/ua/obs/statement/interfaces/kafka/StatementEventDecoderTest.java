package ua.obs.statement.interfaces.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.protobuf.util.JsonFormat;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import ua.obs.statement.domain.operation.AccountOperation;
import ua.obs.statement.integration.paymentwire.AccountOperationEvent;
import ua.obs.statement.testsupport.BankEvents;

class StatementEventDecoderTest {
    private final StatementEventDecoder decoder = new StatementEventDecoder(65536);

    @Test
    void bookingDateDefaultsToTheKyivDayOfPosting() throws Exception {
        Instant lateEvening = Instant.parse("2026-10-10T22:30:00Z");
        AccountOperationEvent event = BankEvents.operation(UUID.randomUUID(), UUID.randomUUID(), "b-1", true, 100,
                LocalDate.of(2026, 1, 1), lateEvening).clearBookingDate().build();
        StatementEventDecoder.Result<AccountOperation> result = decoder.operation(json(event));
        assertThat(result.rejection()).isNull();
        assertThat(result.value().bookingDate()).isEqualTo(LocalDate.of(2026, 10, 11));
    }

    /** Value produced by obs-payment-service; a failure here means the two services no longer understand each other. */
    @Test
    void acceptsTheRecordPublishedByPaymentService() {
        String published = """
                {"schemaVersion":1,"eventId":"019a0000-0000-7000-8000-000000000005","operationId":"019a0000-0000-7000-8000-000000000001","clientId":"019a0000-0000-7000-8000-000000000002","accountId":"019a0000-0000-7000-8000-000000000003","bankOperationId":"bank-1","direction":"POSTED_DIRECTION_OUTGOING","amountMinor":"9007199254740993","currency":"UAH","occurredAt":"2026-10-11T22:30:00.123456Z","bookingDate":"2026-10-12","valueDate":"2026-10-11","counterpartyIban":"UA713223130000026000999010090","counterpartyName":"ТОВ \\"Контрагент\\"","counterpartyTaxId":"12345678","purpose":"Оплата за договором № 1","documentNumber":"D-1","paymentId":"019a0000-0000-7000-8000-000000000004","recordedAt":"2026-10-11T22:30:05Z"}
                """;
        StatementEventDecoder.Result<AccountOperation> result = decoder.operation(published.strip().getBytes(StandardCharsets.UTF_8));
        assertThat(result.rejection()).isNull();
        AccountOperation operation = result.value();
        assertThat(operation.amountMinor()).isEqualTo(9007199254740993L);
        assertThat(operation.occurredAt()).isEqualTo(Instant.parse("2026-10-11T22:30:00.123456Z"));
        assertThat(operation.bookingDate()).isEqualTo(LocalDate.of(2026, 10, 12));
        assertThat(operation.valueDate()).isEqualTo(LocalDate.of(2026, 10, 11));
        assertThat(operation.counterparty().name()).isEqualTo("ТОВ \"Контрагент\"");
        assertThat(operation.counterparty().taxId()).isEqualTo("12345678");
        assertThat(operation.documentNumber()).isEqualTo("D-1");
        assertThat(operation.paymentId()).isEqualTo(UUID.fromString("019a0000-0000-7000-8000-000000000004"));
    }

    @Test
    void reportsStableRejectionCodes() throws Exception {
        AccountOperationEvent valid = BankEvents.operation(UUID.randomUUID(), UUID.randomUUID(), "b-1", false, 100,
                LocalDate.of(2026, 10, 10), Instant.parse("2026-10-10T10:00:00Z")).build();
        assertThat(decoder.operation(json(valid.toBuilder().setSchemaVersion(2).build())).rejection()).isEqualTo("UNSUPPORTED_SCHEMA_VERSION");
        assertThat(decoder.operation(json(valid.toBuilder().setAmountMinor(-1).build())).rejection()).isEqualTo("INVALID_AMOUNT");
        assertThat(decoder.operation(json(valid.toBuilder().setBookingDate("2026-1-1").build())).rejection()).isEqualTo("INVALID_BOOKING_DATE");
        assertThat(decoder.operation(json(valid.toBuilder().setCurrency("UAh").build())).rejection()).isEqualTo("INVALID_CURRENCY");
        assertThat(decoder.operation(json(valid.toBuilder().clearDirection().build())).rejection()).isEqualTo("MISSING_DIRECTION");
        assertThat(decoder.operation("[]".getBytes(StandardCharsets.UTF_8)).rejection()).isEqualTo("INVALID_JSON");
        assertThat(decoder.balance(json(BankEvents.balance(UUID.randomUUID(), UUID.randomUUID(), LocalDate.of(2026, 10, 10), 100, 1, 2,
                Instant.parse("2026-10-10T21:00:00Z")).setClosingBalanceMinor(0).build())).rejection()).isEqualTo("INCONSISTENT_DAY_BALANCE");
    }

    private static byte[] json(com.google.protobuf.MessageOrBuilder message) throws Exception {
        return JsonFormat.printer().print(message).getBytes(StandardCharsets.UTF_8);
    }
}
