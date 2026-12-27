package ua.obs.statement.interfaces.rest;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import ua.obs.statement.application.StatementExport;
import ua.obs.statement.domain.account.AccountId;
import ua.obs.statement.domain.account.ClientId;
import ua.obs.statement.domain.account.CurrencyCode;
import ua.obs.statement.domain.account.StatementAccount;
import ua.obs.statement.domain.operation.AccountOperation;
import ua.obs.statement.domain.operation.Counterparty;
import ua.obs.statement.domain.operation.Direction;
import ua.obs.statement.domain.statement.AccountStatement;
import ua.obs.statement.domain.statement.Reconciliation;
import ua.obs.statement.domain.statement.StatementPeriod;
import ua.obs.statement.domain.statement.StatementStatus;
import ua.obs.statement.domain.statement.StatementTotals;
import ua.obs.statement.domain.statement.Turnover;
import ua.obs.statement.domain.storage.StorageTier;
import ua.obs.statement.testsupport.BankEvents;

class StatementCsvTest {
    @Test
    void textCellsAreQuotedAndFormulaPrefixesNeutralized() {
        assertThat(StatementCsv.text("=HYPERLINK(\"x\")")).isEqualTo("\"'=HYPERLINK(\"\"x\"\")\"");
        assertThat(StatementCsv.text("-1+2")).isEqualTo("'-1+2");
        assertThat(StatementCsv.text("a;b")).isEqualTo("\"a;b\"");
        assertThat(StatementCsv.text("plain")).isEqualTo("plain");
        assertThat(StatementCsv.text(null)).isEmpty();
    }

    @Test
    void writesHeaderRowsAndTrailerComputedFromStreamedRows() throws Exception {
        Instant at = Instant.parse("2026-10-05T07:30:00Z");
        StatementAccount account = new StatementAccount(new AccountId(UUID.randomUUID()), new ClientId(UUID.randomUUID()),
                new CurrencyCode("UAH"), "UA713223130000026000999010090", "Main", "ТОВ \"Ромашка\"");
        AccountStatement statement = new AccountStatement(account, new StatementPeriod(LocalDate.of(2026, 10, 5), LocalDate.of(2026, 10, 5)),
                -250L, 1750L, BigInteger.valueOf(1750), new StatementTotals(new Turnover(1, BigInteger.valueOf(2000)), Turnover.NONE),
                StatementStatus.FINAL, Reconciliation.RECONCILED, StorageTier.HOT);
        AccountOperation incoming = new AccountOperation(BankEvents.uuidV7(at), UUID.randomUUID(), account.client(), account.id(), "b-1",
                Direction.INCOMING, 2000, account.currency(), at, LocalDate.of(2026, 10, 5), null,
                new Counterparty(null, "@evil", "12345678"), "=cmd", null, null, at);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        StatementCsv.write(new StatementExport(statement, sink -> List.of(incoming).forEach(sink)), output);
        String csv = output.toString(StandardCharsets.UTF_8);
        assertThat(csv).startsWith("﻿Виписка по рахунку;UA713223130000026000999010090;UAH\r\n")
                .contains("Компанія;\"ТОВ \"\"Ромашка\"\"\"\r\n").contains("Вхідний залишок;-2.50\r\n")
                .contains("2026-10-05;;2026-10-05 10:30:00;;20.00;'@evil;;12345678;'=cmd;;b-1\r\n")
                .contains("Обороти кредит;1;20.00\r\n").endsWith("Вихідний залишок;17.50\r\n");
    }
}
