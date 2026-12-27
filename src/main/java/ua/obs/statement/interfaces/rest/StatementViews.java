package ua.obs.statement.interfaces.rest;

import java.math.BigInteger;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import ua.obs.statement.domain.operation.AccountOperation;
import ua.obs.statement.domain.statement.AccountStatement;
import ua.obs.statement.domain.statement.OperationPage;
import ua.obs.statement.domain.statement.StatementPeriod;
import ua.obs.statement.domain.statement.Turnover;

/** JSON representations. Amounts are exact integers in currency minor units. */
final class StatementViews {
    record TurnoverView(long count, BigInteger amountMinor) {}

    record StatementView(String accountId, String accountNumber, String accountName, String companyName, String currency,
                         LocalDate from, LocalDate to, Long openingBalanceMinor, Long closingBalanceMinor,
                         BigInteger computedClosingBalanceMinor, TurnoverView credit, TurnoverView debit, String status,
                         String reconciliation) {}

    record OperationView(String bankOperationId, String direction, long amountMinor, String currency, LocalDate bookingDate,
                         LocalDate valueDate, Instant occurredAt, String counterpartyIban, String counterpartyName,
                         String counterpartyTaxId, String purpose, String documentNumber, String paymentId) {}

    record OperationPageView(String accountId, LocalDate from, LocalDate to, List<OperationView> operations, String nextPageToken) {}

    private StatementViews() {}

    static StatementView statement(AccountStatement statement) {
        StatementPeriod period = statement.period();
        return new StatementView(statement.account().id().toString(), statement.account().accountNumber(),
                statement.account().accountName(), statement.account().companyName(), statement.account().currency().value(),
                period.from(), period.to(), statement.openingBalanceMinor(), statement.closingBalanceMinor(),
                statement.computedClosingBalanceMinor(), turnover(statement.totals().credit()), turnover(statement.totals().debit()),
                statement.status().name(), statement.reconciliation().name());
    }

    static OperationPageView page(String accountId, StatementPeriod period, OperationPage page) {
        List<OperationView> operations = new ArrayList<>(page.operations().size());
        for (AccountOperation operation : page.operations()) operations.add(operation(operation));
        return new OperationPageView(accountId, period.from(), period.to(), operations, page.next() == null ? null : page.next().encode());
    }

    static OperationView operation(AccountOperation operation) {
        return new OperationView(operation.bankOperationId(), operation.direction().name(), operation.amountMinor(),
                operation.currency().value(), operation.bookingDate(), operation.valueDate(), operation.occurredAt(),
                operation.counterparty().iban(), operation.counterparty().name(), operation.counterparty().taxId(),
                operation.purpose(), operation.documentNumber(), operation.paymentId() == null ? null : operation.paymentId().toString());
    }

    private static TurnoverView turnover(Turnover turnover) { return new TurnoverView(turnover.count(), turnover.amountMinor()); }
}
