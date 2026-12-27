package ua.obs.statement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import com.google.protobuf.MessageOrBuilder;
import com.google.protobuf.util.JsonFormat;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.clickhouse.ClickHouseContainer;
import org.testcontainers.kafka.KafkaContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import ua.obs.statement.application.BankDays;
import ua.obs.statement.domain.StatementProblem;
import ua.obs.statement.domain.account.AccountAccess;
import ua.obs.statement.domain.account.AccountId;
import ua.obs.statement.domain.account.ClientId;
import ua.obs.statement.domain.account.CompanyAccounts;
import ua.obs.statement.domain.account.CurrencyCode;
import ua.obs.statement.domain.account.CustomerActor;
import ua.obs.statement.domain.account.StatementAccount;
import ua.obs.statement.testsupport.BankEvents;

/** Real Kafka and ClickHouse (hot and cold as separate databases) behind the REST API; Auth/Account are controlled. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "management.tracing.enabled=false", "management.otlp.metrics.export.enabled=false"})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class StatementServiceIntegrationTest {
    private static final String OPERATIONS = "obs.payment.account-operations.v1";
    private static final String BALANCES = "obs.account.day-balances.v1";
    private static final String QUARANTINE = "obs.statement.quarantine.v1";
    private static final UUID CLIENT = UUID.randomUUID();
    private static final ClickHouseContainer CLICKHOUSE = new ClickHouseContainer("clickhouse/clickhouse-server:26.3.25.2");
    private static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka-native:3.8.0");
    private static Client warehouse;
    private static KafkaProducer<String, byte[]> producer;

    static {
        try {
            CLICKHOUSE.start();
            KAFKA.start();
            warehouse = new Client.Builder().addEndpoint(CLICKHOUSE.getHttpUrl()).setUsername(CLICKHOUSE.getUsername())
                    .setPassword(CLICKHOUSE.getPassword()).build();
            warehouse.execute("CREATE DATABASE IF NOT EXISTS statement_hot").get(30, TimeUnit.SECONDS).close();
            warehouse.execute("CREATE DATABASE IF NOT EXISTS statement_cold").get(30, TimeUnit.SECONDS).close();
            try (Admin admin = Admin.create(Map.of("bootstrap.servers", KAFKA.getBootstrapServers()))) {
                admin.createTopics(List.of(new NewTopic(OPERATIONS, 3, (short) 1), new NewTopic(BALANCES, 3, (short) 1),
                        new NewTopic(QUARANTINE, 1, (short) 1))).all().get(30, TimeUnit.SECONDS);
            }
            Map<String, Object> config = new HashMap<>();
            config.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
            config.put(ProducerConfig.ACKS_CONFIG, "all");
            config.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
            config.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, ByteArraySerializer.class);
            producer = new KafkaProducer<>(config);
        } catch (Exception failure) {
            throw new ExceptionInInitializerError(failure);
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry values) {
        values.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        for (String tier : List.of("hot", "cold")) {
            values.add("statement.storage." + tier + ".endpoint", CLICKHOUSE::getHttpUrl);
            values.add("statement.storage." + tier + ".database", () -> "statement_" + tier);
            values.add("statement.storage." + tier + ".username", CLICKHOUSE::getUsername);
            values.add("statement.storage." + tier + ".password", CLICKHOUSE::getPassword);
        }
    }

    @Value("${local.server.port}") int httpPort;
    @Autowired ObjectMapper json;
    @MockitoBean AccountAccess access;
    private final HttpClient http = HttpClient.newHttpClient();
    private final CustomerActor actor = new CustomerActor(UUID.randomUUID(), UUID.randomUUID(), new ClientId(CLIENT), "valid");

    @BeforeEach
    void authorize() {
        when(access.authenticate("valid")).thenReturn(actor);
        when(access.authenticate("expired")).thenThrow(new StatementProblem(StatementProblem.Kind.UNAUTHENTICATED, "INVALID_ACCESS_TOKEN"));
        when(access.requireStatementAccess(eq(actor), any(AccountId.class))).thenAnswer(invocation -> {
            AccountId account = invocation.getArgument(1);
            if (account.value().getMostSignificantBits() == 0) throw new StatementProblem(StatementProblem.Kind.FORBIDDEN, "ACCOUNT_DENIED");
            return new StatementAccount(account, new ClientId(CLIENT), new CurrencyCode("UAH"), "UA713223130000026000999010090",
                    "Main", "ТОВ \"Ромашка\"");
        });
    }

    @AfterAll
    static void close() throws Exception {
        producer.close();
        warehouse.close();
        KAFKA.stop();
        CLICKHOUSE.stop();
    }

    @Test
    void finalStatementReconcilesAndPagesInStatementOrder() throws Exception {
        UUID account = UUID.randomUUID();
        LocalDate first = today().minusDays(5);
        LocalDate second = today().minusDays(4);
        publish(BALANCES, account, BankEvents.balance(CLIENT, account, first.minusDays(1), 5000, 0, 5000, at(first.minusDays(1), 18)));
        publish(BALANCES, account, BankEvents.balance(CLIENT, account, first, 10000, 1500, 2000, at(first, 18)));
        // A later re-close of the second day supersedes the earlier figures.
        publish(BALANCES, account, BankEvents.balance(CLIENT, account, second, 10500, 0, 1, at(second, 18)));
        publish(BALANCES, account, BankEvents.balance(CLIENT, account, second, 10500, 0, 3000, at(second, 20)));
        publish(OPERATIONS, account, BankEvents.operation(CLIENT, account, "op-1", true, 2000, first, at(first, 9)));
        publish(OPERATIONS, account, BankEvents.operation(CLIENT, account, "op-2", false, 1500, first, at(first, 10))
                .setPurpose("=HYPERLINK(\"http://x\")"));
        publish(OPERATIONS, account, BankEvents.operation(CLIENT, account, "op-3", true, 3000, second, at(second, 9)));
        publish(OPERATIONS, account, BankEvents.operation(CLIENT, account, "op-3", true, 3000, second, at(second, 9)));
        await().atMost(Duration.ofSeconds(60)).untilAsserted(() -> {
            for (String database : List.of("statement_hot", "statement_cold")) {
                assertThat(count(database, "account_operations", account)).isEqualTo(3);
                assertThat(count(database, "account_day_balances", account)).isEqualTo(3);
            }
        });

        JsonNode statement = getJson("/accounts/" + account + "/statement?from=" + first + "&to=" + second, "valid", 200);
        assertThat(statement.get("openingBalanceMinor").asLong()).isEqualTo(10000);
        assertThat(statement.get("closingBalanceMinor").asLong()).isEqualTo(13500);
        assertThat(statement.get("credit").get("count").asLong()).isEqualTo(2);
        assertThat(statement.get("credit").get("amountMinor").asLong()).isEqualTo(5000);
        assertThat(statement.get("debit").get("amountMinor").asLong()).isEqualTo(1500);
        assertThat(statement.get("status").asString()).isEqualTo("FINAL");
        assertThat(statement.get("reconciliation").asString()).isEqualTo("RECONCILED");

        JsonNode page = getJson("/accounts/" + account + "/statement/operations?from=" + first + "&to=" + second + "&size=2", "valid", 200);
        List<String> ids = new ArrayList<>();
        page.get("operations").forEach(operation -> ids.add(operation.get("bankOperationId").asString()));
        JsonNode rest = getJson("/accounts/" + account + "/statement/operations?from=" + first + "&to=" + second + "&size=2&pageToken="
                + page.get("nextPageToken").asString(), "valid", 200);
        rest.get("operations").forEach(operation -> ids.add(operation.get("bankOperationId").asString()));
        assertThat(ids).containsExactly("op-1", "op-2", "op-3");
        assertThat(rest.get("nextPageToken").isNull()).isTrue();
        JsonNode outgoing = getJson("/accounts/" + account + "/statement/operations?from=" + first + "&to=" + second + "&direction=OUTGOING",
                "valid", 200);
        assertThat(outgoing.get("operations")).hasSize(1);
        getJson("/accounts/" + account + "/statement/operations?from=" + first + "&to=" + second + "&direction=OUTGOING&pageToken="
                + page.get("nextPageToken").asString(), "valid", 400);

        HttpResponse<String> csv = get("/accounts/" + account + "/statement.csv?from=" + first + "&to=" + second, "valid");
        assertThat(csv.statusCode()).isEqualTo(200);
        assertThat(csv.headers().firstValue("Content-Type").orElseThrow()).startsWith("text/csv");
        assertThat(csv.headers().firstValue("Content-Disposition").orElseThrow()).contains("attachment");
        assertThat(csv.body()).startsWith("﻿Виписка по рахунку;UA713223130000026000999010090;UAH")
                .contains("\"'=HYPERLINK(\"\"http://x\"\")\"").contains("Обороти кредит;2;50.00").contains("Вихідний залишок;135.00");
    }

    @Test
    void companiesFlowKeepsTransfersBetweenThemOutOfIncomeAndExpense() throws Exception {
        UUID second = UUID.randomUUID();
        var own = new StatementAccount(new AccountId(UUID.randomUUID()), new ClientId(CLIENT), new CurrencyCode("UAH"), "UA023223130000000000000000029", "Main", "Перша");
        var sister = new StatementAccount(new AccountId(UUID.randomUUID()), new ClientId(second), new CurrencyCode("UAH"), "UA903052992990004149123456789", "Main", "Друга");
        var hidden = UUID.randomUUID();
        var both = List.of(new CompanyAccounts(own.client(), "Перша", List.of(own)), new CompanyAccounts(sister.client(), "Друга", List.of(sister)));
        when(access.companies(eq(actor), any())).thenReturn(both);
        LocalDate day = today().minusDays(2);
        publish(OPERATIONS, own.id().value(), BankEvents.operation(CLIENT, own.id().value(), "SAME", false, 700, day, at(day, 10)).setCounterpartyIban(sister.accountNumber()));
        publish(OPERATIONS, sister.id().value(), BankEvents.operation(second, sister.id().value(), "SAME", true, 700, day, at(day, 10)).setCounterpartyIban(own.accountNumber()));
        publish(OPERATIONS, own.id().value(), BankEvents.operation(CLIENT, own.id().value(), "IN", true, 5_000, day, at(day, 9)));
        publish(OPERATIONS, sister.id().value(), BankEvents.operation(second, sister.id().value(), "OUT", false, 1_200, day, at(day, 11)));
        publish(OPERATIONS, hidden, BankEvents.operation(second, hidden, "HIDDEN", false, 9_999, day, at(day, 11)));
        await().atMost(Duration.ofSeconds(30)).until(() -> count("statement_hot", "account_operations", own.id().value()) == 2
                && count("statement_hot", "account_operations", sister.id().value()) == 2 && count("statement_hot", "account_operations", hidden) == 1);

        String period = "from=" + day + "&to=" + day;
        JsonNode summary = getJson("/companies/summary?" + period, "valid", 200);
        JsonNode total = summary.path("totals").get(0);
        assertThat(summary.path("totals").size()).isEqualTo(1);
        assertThat(total.path("incoming").path("amountMinor").longValue()).isEqualTo(5_000);
        assertThat(total.path("outgoing").path("amountMinor").longValue()).isEqualTo(1_200);
        assertThat(total.path("internalIncoming").path("amountMinor").longValue()).isEqualTo(700);
        assertThat(total.path("internalOutgoing").path("amountMinor").longValue()).isEqualTo(700);
        assertThat(summary.path("companies").get(1).path("flows").get(0).path("incoming").path("count").longValue()).isZero();

        // Both sides of the transfer have the same bank id and time, so the page border falls between them.
        List<String> seen = new ArrayList<>();
        String token = null;
        do {
            JsonNode page = getJson("/companies/operations?size=1&" + period + (token == null ? "" : "&pageToken=" + token), "valid", 200);
            page.path("operations").forEach(row -> seen.add(row.path("companyName").stringValue() + ":" + row.path("operation").path("bankOperationId").stringValue() + ":" + row.path("internal").booleanValue()));
            token = page.path("nextPageToken").isString() ? page.path("nextPageToken").stringValue() : null;
        } while (token != null);
        assertThat(seen).hasSize(4).startsWith("Перша:IN:false").endsWith("Друга:OUT:false").contains("Перша:SAME:true", "Друга:SAME:true");
        assertThat(getJson("/companies/operations?internal=false&direction=OUTGOING&" + period, "valid", 200).path("operations").size()).isEqualTo(1);

        String first = getJson("/companies/operations?size=1&" + period, "valid", 200).path("nextPageToken").stringValue();
        when(access.companies(eq(actor), any())).thenReturn(both.subList(0, 1));
        assertThat(getJson("/companies/operations?size=1&" + period + "&pageToken=" + first, "valid", 400).path("code").stringValue()).isEqualTo("INVALID_PAGE_TOKEN");
        // Alone, the first company really spent the 700.
        assertThat(getJson("/companies/summary?" + period, "valid", 200).path("totals").get(0).path("outgoing").path("amountMinor").longValue()).isEqualTo(700);
        getJson("/companies/summary?companyIds=" + second + "&" + period, "valid", 403);
        when(access.companies(eq(actor), any())).thenReturn(List.of());
        assertThat(getJson("/companies/operations?" + period, "valid", 200).path("operations").isEmpty()).isTrue();
        getJson("/companies/summary?" + period, "expired", 401);
    }

    @Test
    void openDaysArePreliminaryAndDisagreementsAreReported() throws Exception {
        UUID account = UUID.randomUUID();
        LocalDate day = today().minusDays(3);
        publish(BALANCES, account, BankEvents.balance(CLIENT, account, day, 700, 0, 300, at(day, 18)));
        publish(OPERATIONS, account, BankEvents.operation(CLIENT, account, "only", true, 200, day, at(day, 9)));
        publish(OPERATIONS, account, BankEvents.operation(CLIENT, account, "today", true, 50, today(), Instant.now().minusSeconds(60)));
        await().atMost(Duration.ofSeconds(60)).until(() -> count("statement_hot", "account_operations", account) == 2);
        JsonNode closed = getJson("/accounts/" + account + "/statement?from=" + day + "&to=" + day, "valid", 200);
        assertThat(closed.get("reconciliation").asString()).isEqualTo("DISCREPANCY");
        assertThat(closed.get("computedClosingBalanceMinor").asLong()).isEqualTo(900);
        assertThat(closed.get("closingBalanceMinor").asLong()).isEqualTo(1000);
        JsonNode open = getJson("/accounts/" + account + "/statement?from=" + today() + "&to=" + today(), "valid", 200);
        assertThat(open.get("status").asString()).isEqualTo("PRELIMINARY");
        assertThat(open.get("reconciliation").asString()).isEqualTo("BALANCES_UNAVAILABLE");
        assertThat(open.get("openingBalanceMinor").isNull()).isTrue();
    }

    @Test
    void historicalPeriodsAreServedFromTheColdTier() throws Exception {
        UUID account = UUID.randomUUID();
        LocalDate old = today().minusDays(300);
        warehouse.execute("INSERT INTO statement_cold.account_operations (client_id, account_id, booking_date, occurred_at, bank_operation_id, "
                + "operation_id, event_id, direction, amount_minor, currency, recorded_at, received_at) VALUES ('" + CLIENT + "', '" + account
                + "', '" + old + "', now64(6), 'cold-only', generateUUIDv4(), generateUUIDv7(), 'INCOMING', 4200, 'UAH', now64(6), now64(6))")
                .get(30, TimeUnit.SECONDS).close();
        JsonNode statement = getJson("/accounts/" + account + "/statement?from=" + old + "&to=" + old, "valid", 200);
        assertThat(statement.get("credit").get("amountMinor").asLong()).isEqualTo(4200);
        JsonNode recent = getJson("/accounts/" + account + "/statement?from=" + today().minusDays(30) + "&to=" + today(), "valid", 200);
        assertThat(recent.get("credit").get("count").asLong()).isZero();
    }

    @Test
    void invalidBankFactsAreQuarantinedByBothTiers() throws Exception {
        UUID account = UUID.randomUUID();
        LocalDate day = today().minusDays(2);
        publish(BALANCES, account, BankEvents.balance(CLIENT, account, day, 100, 0, 5, at(day, 18)).setClosingBalanceMinor(1));
        publish(OPERATIONS, account, BankEvents.operation(CLIENT, account, "future", true, 1, day, Instant.now().plus(Duration.ofHours(2))));
        List<String> rejections = quarantined(account.toString(), 4);
        assertThat(rejections).containsExactlyInAnyOrder("HOT:INCONSISTENT_DAY_BALANCE", "COLD:INCONSISTENT_DAY_BALANCE",
                "HOT:OCCURRED_AT_IN_FUTURE", "COLD:OCCURRED_AT_IN_FUTURE");
    }

    @Test
    void accessAndPeriodsAreEnforced() throws Exception {
        UUID account = UUID.randomUUID();
        String path = "/accounts/" + account + "/statement?from=" + today().minusDays(1) + "&to=" + today();
        assertThat(get(path, null).statusCode()).isEqualTo(401);
        assertThat(getJson(path, "expired", 401).get("code").asString()).isEqualTo("INVALID_ACCESS_TOKEN");
        assertThat(getJson("/accounts/" + new UUID(0, 0x8000000000000001L) + "/statement?from=" + today() + "&to=" + today(), "valid", 403)
                .get("code").asString()).isEqualTo("ACCOUNT_DENIED");
        assertThat(getJson("/accounts/" + account + "/statement?from=" + today().minusDays(400) + "&to=" + today(), "valid", 400)
                .get("code").asString()).isEqualTo("PERIOD_TOO_LONG");
        assertThat(getJson("/accounts/" + account + "/statement?from=" + today() + "&to=" + today().plusDays(1), "valid", 400)
                .get("code").asString()).isEqualTo("PERIOD_IN_FUTURE");
        assertThat(getJson("/accounts/" + account + "/statement?from=yesterday&to=" + today(), "valid", 400).get("code").asString())
                .isEqualTo("INVALID_REQUEST");
        HttpResponse<String> readiness = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + httpPort + "/actuator/health/readiness"))
                .build(), HttpResponse.BodyHandlers.ofString());
        assertThat(readiness.statusCode()).isEqualTo(200);
    }

    private static LocalDate today() { return BankDays.dateOf(Instant.now()); }

    private static Instant at(LocalDate day, int hour) { return day.atTime(LocalTime.of(hour, 0)).atZone(BankDays.ZONE).toInstant(); }

    private static void publish(String topic, UUID account, MessageOrBuilder event) throws Exception {
        byte[] value = JsonFormat.printer().print(event).getBytes(StandardCharsets.UTF_8);
        producer.send(new ProducerRecord<>(topic, account.toString(), value)).get(10, TimeUnit.SECONDS);
    }

    private static long count(String database, String table, UUID account) {
        List<GenericRecord> rows = warehouse.queryAll("SELECT count() AS c FROM " + database + "." + table + " FINAL WHERE account_id = toUUID('"
                + account + "')");
        return rows.getFirst().getLong("c");
    }

    private HttpResponse<String> get(String path, String token) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + httpPort + "/api/v1/statements" + path));
        if (token != null) request.header("Authorization", "Bearer " + token);
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private JsonNode getJson(String path, String token, int status) throws Exception {
        HttpResponse<String> response = get(path, token);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        return json.readTree(response.body());
    }

    private static List<String> quarantined(String key, int expected) {
        Map<String, Object> config = new HashMap<>();
        config.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        config.put(ConsumerConfig.GROUP_ID_CONFIG, "test-" + UUID.randomUUID());
        config.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        config.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        config.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, ByteArrayDeserializer.class);
        List<String> rejections = new ArrayList<>();
        try (KafkaConsumer<String, byte[]> consumer = new KafkaConsumer<>(config)) {
            consumer.subscribe(List.of(QUARANTINE));
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
            while (rejections.size() < expected && System.nanoTime() < deadline) {
                for (ConsumerRecord<String, byte[]> record : consumer.poll(Duration.ofMillis(500))) {
                    if (!key.equals(record.key())) continue;
                    rejections.add(new String(record.headers().lastHeader("obs-statement-tier").value(), StandardCharsets.US_ASCII) + ":"
                            + new String(record.headers().lastHeader("obs-statement-rejection").value(), StandardCharsets.US_ASCII));
                }
            }
        }
        return rejections;
    }
}
