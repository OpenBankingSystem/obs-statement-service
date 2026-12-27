package ua.obs.statement.infrastructure.clickhouse;

import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.ServerException;
import com.clickhouse.client.api.data_formats.ClickHouseBinaryFormatReader;
import com.clickhouse.client.api.insert.InsertResponse;
import com.clickhouse.client.api.insert.InsertSettings;
import com.clickhouse.client.api.query.QueryResponse;
import com.clickhouse.client.api.query.QuerySettings;
import com.clickhouse.data.ClickHouseFormat;
import java.io.ByteArrayInputStream;
import java.math.BigInteger;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;
import ua.obs.statement.domain.account.AccountId;
import ua.obs.statement.domain.account.CurrencyCode;
import ua.obs.statement.domain.statement.CompaniesTurnover;
import ua.obs.statement.domain.account.StatementAccount;
import ua.obs.statement.domain.balance.DayBalance;
import ua.obs.statement.domain.operation.AccountOperation;
import ua.obs.statement.domain.operation.Direction;
import ua.obs.statement.domain.statement.OperationCursor;
import ua.obs.statement.domain.statement.StatementPeriod;
import ua.obs.statement.domain.statement.StatementTotals;
import ua.obs.statement.domain.statement.Turnover;
import ua.obs.statement.domain.storage.StatementStorageUnavailable;
import ua.obs.statement.domain.storage.StatementStore;

/**
 * One tier's statement tables. User-supplied values travel only as server-side query
 * parameters; inlined SQL text comes exclusively from Java enum names and constants.
 */
final class ClickHouseStatementStore implements StatementStore {
    private static final Logger LOG = LoggerFactory.getLogger(ClickHouseStatementStore.class);
    private static final String OPERATIONS = "account_operations";
    private static final String BALANCES = "account_day_balances";
    private static final String STATEMENT_ORDER = " ORDER BY booking_date, occurred_at, bank_operation_id";
    private static final String INTERNAL = "has({ibans:Array(String)}, counterparty_iban)";
    private static final String ACROSS_KEY = "concat(toString(account_id), '|', bank_operation_id)";
    private final Client client;
    private final Duration timeout;
    private final Duration exportTimeout;
    private final JsonMapper json;

    ClickHouseStatementStore(Client client, Duration timeout, Duration exportTimeout, JsonMapper json) {
        this.client = client;
        this.timeout = timeout;
        this.exportTimeout = exportTimeout;
        this.json = json;
    }

    @Override
    public void appendOperations(List<AccountOperation> operations, Instant receivedAt) {
        if (!operations.isEmpty()) insert(OPERATIONS, StatementRows.operations(json, operations, receivedAt));
    }

    @Override
    public void appendBalances(List<DayBalance> balances, Instant receivedAt) {
        if (!balances.isEmpty()) insert(BALANCES, StatementRows.balances(json, balances, receivedAt));
    }

    @Override
    public StatementTotals totals(StatementAccount account, StatementPeriod period) {
        Map<String, Object> parameters = scope(account, period);
        String sql = "SELECT countIf(direction = 'INCOMING') AS o_credit_count, "
                + "toString(sumIf(toInt128(amount_minor), direction = 'INCOMING')) AS o_credit_minor, "
                + "countIf(direction = 'OUTGOING') AS o_debit_count, "
                + "toString(sumIf(toInt128(amount_minor), direction = 'OUTGOING')) AS o_debit_minor FROM " + OPERATIONS
                + " FINAL WHERE " + scopeCondition();
        List<StatementTotals> rows = query(sql, parameters, timeout, row -> new StatementTotals(
                new Turnover(row.getLong("o_credit_count"), new BigInteger(row.getString("o_credit_minor"))),
                new Turnover(row.getLong("o_debit_count"), new BigInteger(row.getString("o_debit_minor")))));
        return rows.isEmpty() ? new StatementTotals(Turnover.NONE, Turnover.NONE) : rows.getFirst();
    }

    @Override
    public Map<LocalDate, DayBalance> balances(StatementAccount account, Collection<LocalDate> dates) {
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("client_id", account.client().toString());
        parameters.put("account_id", account.id().toString());
        StringJoiner literal = new StringJoiner(",", "[", "]");
        for (LocalDate date : dates) literal.add("'" + date + "'");
        parameters.put("dates", literal.toString());
        String sql = "SELECT " + StatementRows.BALANCE_COLUMNS + " FROM " + BALANCES + " FINAL WHERE client_id = toUUID({client_id:String})"
                + " AND account_id = toUUID({account_id:String}) AND has({dates:Array(Date)}, balance_date)";
        Map<LocalDate, DayBalance> balances = new LinkedHashMap<>();
        for (DayBalance balance : query(sql, parameters, timeout, StatementRows::balance)) balances.put(balance.date(), balance);
        return balances;
    }

    @Override
    public List<AccountOperation> operations(StatementAccount account, StatementPeriod period, Direction direction,
                                             OperationCursor after, int limit) {
        Map<String, Object> parameters = scope(account, period);
        StringBuilder sql = new StringBuilder("SELECT ").append(StatementRows.OPERATION_COLUMNS).append(" FROM ").append(OPERATIONS)
                .append(" FINAL WHERE ").append(scopeCondition());
        if (direction != null) sql.append(" AND direction = '").append(direction.name()).append('\'');
        if (after != null) {
            sql.append(" AND (booking_date, occurred_at, bank_operation_id) > (toDate({cursor_date:String}), "
                    + "fromUnixTimestamp64Micro({cursor_at:Int64}, 'UTC'), {cursor_id:String})");
            parameters.put("cursor_date", after.bookingDate().toString());
            parameters.put("cursor_at", micros(after.occurredAt()));
            parameters.put("cursor_id", after.bankOperationId());
        }
        sql.append(STATEMENT_ORDER).append(" LIMIT {limit:UInt32}");
        parameters.put("limit", limit);
        return query(sql.toString(), parameters, timeout, StatementRows::operation);
    }

    @Override
    public List<CompaniesTurnover> turnovers(List<StatementAccount> accounts, StatementPeriod period) {
        String sql = "SELECT toString(account_id) AS o_account, toString(currency) AS o_currency, toString(direction) AS o_direction, " + INTERNAL + " AS o_internal, "
                + "count() AS o_count, toString(sum(toInt128(amount_minor))) AS o_minor FROM " + OPERATIONS + " FINAL WHERE " + companiesCondition()
                + " GROUP BY o_account, o_currency, o_direction, o_internal";
        return query(sql, companies(accounts, period), timeout, row -> new CompaniesTurnover(AccountId.parse(row.getString("o_account")),
                new CurrencyCode(row.getString("o_currency")), Direction.valueOf(row.getString("o_direction")), row.getLong("o_internal") == 1,
                new Turnover(row.getLong("o_count"), new BigInteger(row.getString("o_minor")))));
    }

    @Override
    public List<AccountOperation> operations(List<StatementAccount> accounts, StatementPeriod period, Direction direction, Boolean internal,
                                             OperationCursor after, int limit) {
        Map<String, Object> parameters = companies(accounts, period);
        StringBuilder sql = new StringBuilder("SELECT ").append(StatementRows.OPERATION_COLUMNS).append(" FROM ").append(OPERATIONS)
                .append(" FINAL WHERE ").append(companiesCondition());
        if (direction != null) sql.append(" AND direction = '").append(direction.name()).append('\'');
        if (internal != null) sql.append(" AND ").append(INTERNAL).append(internal ? " = 1" : " = 0");
        if (after != null) {
            sql.append(" AND (booking_date, occurred_at, ").append(ACROSS_KEY).append(") > (toDate({cursor_date:String}), "
                    + "fromUnixTimestamp64Micro({cursor_at:Int64}, 'UTC'), {cursor_id:String})");
            parameters.put("cursor_date", after.bookingDate().toString());
            parameters.put("cursor_at", micros(after.occurredAt()));
            parameters.put("cursor_id", after.bankOperationId());
        }
        sql.append(" ORDER BY booking_date, occurred_at, ").append(ACROSS_KEY).append(" LIMIT {limit:UInt32}");
        parameters.put("limit", limit);
        return query(sql.toString(), parameters, timeout, StatementRows::operation);
    }

    /** The first two conditions use the sorting key; the third keeps each account with its own company and currency. */
    private static String companiesCondition() {
        return "client_id IN {client_ids:Array(UUID)} AND account_id IN {account_ids:Array(UUID)}"
                + " AND has({scopes:Array(String)}, concat(toString(client_id), '|', toString(account_id), '|', toString(currency)))"
                + " AND booking_date >= toDate({period_from:String}) AND booking_date <= toDate({period_to:String})";
    }

    private static Map<String, Object> companies(List<StatementAccount> accounts, StatementPeriod period) {
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("client_ids", literal(accounts.stream().map(account -> account.client().toString())));
        parameters.put("account_ids", literal(accounts.stream().map(account -> account.id().toString())));
        parameters.put("scopes", literal(accounts.stream().map(account -> account.client() + "|" + account.id() + "|" + account.currency().value())));
        parameters.put("ibans", literal(accounts.stream().map(StatementAccount::accountNumber)
                .filter(iban -> iban != null && iban.matches("[A-Z0-9]{1,34}"))));
        parameters.put("period_from", period.from().toString());
        parameters.put("period_to", period.to().toString());
        return parameters;
    }

    /** Values are identifiers, currency codes and checked account numbers, so none can contain a quote. */
    private static String literal(java.util.stream.Stream<String> values) {
        return values.distinct().map(value -> "'" + value + "'").collect(java.util.stream.Collectors.joining(",", "[", "]"));
    }

    @Override
    public void forEachOperation(StatementAccount account, StatementPeriod period, Consumer<AccountOperation> sink) {
        String sql = "SELECT " + StatementRows.OPERATION_COLUMNS + " FROM " + OPERATIONS + " FINAL WHERE " + scopeCondition() + STATEMENT_ORDER;
        stream(sql, scope(account, period), exportTimeout, row -> sink.accept(StatementRows.operation(row)));
    }

    boolean ping() {
        try {
            return client.ping(Math.min(timeout.toMillis(), 2000L));
        } catch (RuntimeException exception) {
            return false;
        }
    }

    private static String scopeCondition() {
        return "client_id = toUUID({client_id:String}) AND account_id = toUUID({account_id:String}) AND currency = {currency:String}"
                + " AND booking_date >= toDate({period_from:String}) AND booking_date <= toDate({period_to:String})";
    }

    private static Map<String, Object> scope(StatementAccount account, StatementPeriod period) {
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("client_id", account.client().toString());
        parameters.put("account_id", account.id().toString());
        parameters.put("currency", account.currency().value());
        parameters.put("period_from", period.from().toString());
        parameters.put("period_to", period.to().toString());
        return parameters;
    }

    private static long micros(Instant instant) {
        return Math.addExact(Math.multiplyExact(instant.getEpochSecond(), 1_000_000L), instant.getNano() / 1_000L);
    }

    private void insert(String table, byte[] rows) {
        InsertSettings settings = new InsertSettings().serverSetting("input_format_skip_unknown_fields", "0");
        try (InsertResponse response = client.insert(table, new ByteArrayInputStream(rows), ClickHouseFormat.JSONEachRow, settings)
                .get(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
            response.getMetrics();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new StatementStorageUnavailable("Statement insert interrupted", exception);
        } catch (Exception exception) {
            throw failure("insert", exception);
        }
    }

    private <T> List<T> query(String sql, Map<String, Object> parameters, Duration limit,
                              Function<ClickHouseBinaryFormatReader, T> mapper) {
        List<T> rows = new ArrayList<>();
        stream(sql, parameters, limit, row -> rows.add(mapper.apply(row)));
        return rows;
    }

    private void stream(String sql, Map<String, Object> parameters, Duration limit, Consumer<ClickHouseBinaryFormatReader> rows) {
        QuerySettings settings = new QuerySettings()
                .serverSetting("max_execution_time", Long.toString(Math.max(1L, limit.toSeconds())))
                .serverSetting("readonly", "2");
        try (QueryResponse response = client.query(sql, parameters, settings).get(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
            ClickHouseBinaryFormatReader reader = client.newBinaryFormatReader(response);
            while (reader.hasNext()) {
                reader.next();
                rows.accept(reader);
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new StatementStorageUnavailable("Statement query interrupted", exception);
        } catch (StatementStorageUnavailable exception) {
            throw exception;
        } catch (Exception exception) {
            throw failure("query", exception);
        }
    }

    /** Logs only the failure type and server error code; messages may echo query values. */
    private static StatementStorageUnavailable failure(String operation, Exception exception) {
        Throwable cause = exception;
        while (cause.getCause() != null && cause.getCause() != cause) cause = cause.getCause();
        String code = cause instanceof ServerException server ? Integer.toString(server.getCode()) : "-";
        LOG.warn("ClickHouse statement {} failed: type={} code={}", operation, cause.getClass().getName(), code);
        return new StatementStorageUnavailable("Statement " + operation + " failed", exception);
    }
}
