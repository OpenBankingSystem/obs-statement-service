package ua.obs.statement.infrastructure.clickhouse;

import com.clickhouse.client.api.data_formats.ClickHouseBinaryFormatReader;
import java.io.ByteArrayOutputStream;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.UUID;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import ua.obs.statement.domain.account.AccountId;
import ua.obs.statement.domain.account.ClientId;
import ua.obs.statement.domain.account.CurrencyCode;
import ua.obs.statement.domain.balance.DayBalance;
import ua.obs.statement.domain.operation.AccountOperation;
import ua.obs.statement.domain.operation.Counterparty;
import ua.obs.statement.domain.operation.Direction;

/** Row mapping for the statement tables. Output aliases carry a prefix so they never shadow WHERE columns. */
final class StatementRows {
    static final String OPERATION_COLUMNS = "toString(event_id) AS o_event_id, toString(operation_id) AS o_operation_id, "
            + "toString(client_id) AS o_client_id, toString(account_id) AS o_account_id, bank_operation_id AS o_bank_operation_id, "
            + "toString(direction) AS o_direction, amount_minor AS o_amount_minor, toString(currency) AS o_currency, "
            + "occurred_at AS o_occurred_at, toString(booking_date) AS o_booking_date, ifNull(toString(value_date), '') AS o_value_date, "
            + "counterparty_iban AS o_counterparty_iban, counterparty_name AS o_counterparty_name, "
            + "counterparty_tax_id AS o_counterparty_tax_id, purpose AS o_purpose, document_number AS o_document_number, "
            + "ifNull(toString(payment_id), '') AS o_payment_id, recorded_at AS o_recorded_at";
    static final String BALANCE_COLUMNS = "toString(event_id) AS o_event_id, toString(client_id) AS o_client_id, "
            + "toString(account_id) AS o_account_id, toString(currency) AS o_currency, toString(balance_date) AS o_balance_date, "
            + "opening_balance_minor AS o_opening, closing_balance_minor AS o_closing, debit_turnover_minor AS o_debit, "
            + "credit_turnover_minor AS o_credit, closed_at AS o_closed_at";
    private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSSSSS").withZone(ZoneOffset.UTC);

    private StatementRows() {}

    static String timestamp(Instant instant) { return TIMESTAMP.format(instant); }

    static byte[] operations(JsonMapper json, Iterable<AccountOperation> operations, Instant receivedAt) {
        ByteArrayOutputStream rows = new ByteArrayOutputStream();
        for (AccountOperation operation : operations) {
            ObjectNode row = json.createObjectNode();
            row.put("client_id", operation.client().toString());
            row.put("account_id", operation.account().toString());
            row.put("booking_date", operation.bookingDate().toString());
            row.put("occurred_at", timestamp(operation.occurredAt()));
            row.put("bank_operation_id", operation.bankOperationId());
            row.put("operation_id", operation.operationId().toString());
            row.put("event_id", operation.eventId().toString());
            row.put("direction", operation.direction().name());
            row.put("amount_minor", operation.amountMinor());
            row.put("currency", operation.currency().value());
            if (operation.valueDate() == null) row.putNull("value_date");
            else row.put("value_date", operation.valueDate().toString());
            row.put("counterparty_iban", empty(operation.counterparty().iban()));
            row.put("counterparty_name", empty(operation.counterparty().name()));
            row.put("counterparty_tax_id", empty(operation.counterparty().taxId()));
            row.put("purpose", empty(operation.purpose()));
            row.put("document_number", empty(operation.documentNumber()));
            if (operation.paymentId() == null) row.putNull("payment_id");
            else row.put("payment_id", operation.paymentId().toString());
            row.put("recorded_at", timestamp(operation.recordedAt()));
            row.put("received_at", timestamp(receivedAt));
            rows.writeBytes(json.writeValueAsBytes(row));
            rows.write('\n');
        }
        return rows.toByteArray();
    }

    static byte[] balances(JsonMapper json, Iterable<DayBalance> balances, Instant receivedAt) {
        ByteArrayOutputStream rows = new ByteArrayOutputStream();
        for (DayBalance balance : balances) {
            ObjectNode row = json.createObjectNode();
            row.put("client_id", balance.client().toString());
            row.put("account_id", balance.account().toString());
            row.put("balance_date", balance.date().toString());
            row.put("currency", balance.currency().value());
            row.put("opening_balance_minor", balance.openingMinor());
            row.put("closing_balance_minor", balance.closingMinor());
            row.put("debit_turnover_minor", balance.debitTurnoverMinor());
            row.put("credit_turnover_minor", balance.creditTurnoverMinor());
            row.put("closed_at", timestamp(balance.closedAt()));
            row.put("event_id", balance.eventId().toString());
            row.put("received_at", timestamp(receivedAt));
            rows.writeBytes(json.writeValueAsBytes(row));
            rows.write('\n');
        }
        return rows.toByteArray();
    }

    static AccountOperation operation(ClickHouseBinaryFormatReader row) {
        String valueDate = row.getString("o_value_date");
        String paymentId = row.getString("o_payment_id");
        return new AccountOperation(UUID.fromString(row.getString("o_event_id")), UUID.fromString(row.getString("o_operation_id")),
                ClientId.parse(row.getString("o_client_id")), AccountId.parse(row.getString("o_account_id")),
                row.getString("o_bank_operation_id"), Direction.valueOf(row.getString("o_direction")), row.getLong("o_amount_minor"),
                new CurrencyCode(row.getString("o_currency")), row.getInstant("o_occurred_at"),
                LocalDate.parse(row.getString("o_booking_date")), valueDate.isEmpty() ? null : LocalDate.parse(valueDate),
                new Counterparty(nullable(row.getString("o_counterparty_iban")), nullable(row.getString("o_counterparty_name")),
                        nullable(row.getString("o_counterparty_tax_id"))),
                nullable(row.getString("o_purpose")), nullable(row.getString("o_document_number")),
                paymentId.isEmpty() ? null : UUID.fromString(paymentId), row.getInstant("o_recorded_at"));
    }

    static DayBalance balance(ClickHouseBinaryFormatReader row) {
        return new DayBalance(UUID.fromString(row.getString("o_event_id")), ClientId.parse(row.getString("o_client_id")),
                AccountId.parse(row.getString("o_account_id")), new CurrencyCode(row.getString("o_currency")),
                LocalDate.parse(row.getString("o_balance_date")), row.getLong("o_opening"), row.getLong("o_closing"),
                row.getLong("o_debit"), row.getLong("o_credit"), row.getInstant("o_closed_at"));
    }

    private static String empty(String value) { return value == null ? "" : value; }

    private static String nullable(String value) { return value == null || value.isEmpty() ? null : value; }
}
