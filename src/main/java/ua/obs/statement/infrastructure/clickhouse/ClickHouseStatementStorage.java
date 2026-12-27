package ua.obs.statement.infrastructure.clickhouse;

import com.clickhouse.client.api.Client;
import java.time.Duration;
import java.time.Period;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;
import ua.obs.statement.domain.storage.RetentionPolicy;
import ua.obs.statement.domain.storage.StatementStore;
import ua.obs.statement.domain.storage.StatementStores;
import ua.obs.statement.domain.storage.StorageTier;

/**
 * Owns both ClickHouse connections. Hot tables expire days older than the retention; cold
 * tables keep everything. Both tiers on the same database are rejected because the hot TTL
 * would then delete the cold history.
 */
@Component
public class ClickHouseStatementStorage implements StatementStores, DisposableBean {
    private static final String MIGRATIONS = "classpath:clickhouse/V*__*.sql";
    private final Client hotClient;
    private final Client coldClient;
    private final ClickHouseStatementStore hot;
    private final ClickHouseStatementStore cold;

    public ClickHouseStatementStorage(ClickHouseStorageProperties properties, RetentionPolicy retention) {
        Duration timeout = properties.timeout() == null ? Duration.ofSeconds(30) : properties.timeout();
        Duration exportTimeout = properties.exportTimeout() == null ? Duration.ofMinutes(5) : properties.exportTimeout();
        validate(properties.hot(), "hot");
        validate(properties.cold(), "cold");
        if (properties.hot().endpoint().equals(properties.cold().endpoint())
                && properties.hot().database().equals(properties.cold().database()))
            throw new IllegalArgumentException("Hot and cold statement tiers must use different ClickHouse databases");
        hotClient = client(properties.hot(), exportTimeout);
        Client cold = null;
        try {
            cold = client(properties.cold(), exportTimeout);
            if (properties.migrate()) {
                ClickHouseMigrator migrator = new ClickHouseMigrator(MIGRATIONS);
                migrator.migrate(hotClient, timeout, Map.of("ttl_operations", ttl("booking_date", retention.hotRetention()),
                        "ttl_balances", ttl("balance_date", retention.hotRetention())));
                migrator.migrate(cold, timeout, Map.of("ttl_operations", "", "ttl_balances", ""));
            }
        } catch (RuntimeException exception) {
            hotClient.close();
            if (cold != null) cold.close();
            throw exception;
        }
        coldClient = cold;
        JsonMapper json = JsonMapper.builder().build();
        hot = new ClickHouseStatementStore(hotClient, timeout, exportTimeout, json);
        this.cold = new ClickHouseStatementStore(coldClient, timeout, exportTimeout, json);
    }

    @Override
    public StatementStore tier(StorageTier tier) {
        return switch (tier) {
            case HOT -> hot;
            case COLD -> cold;
        };
    }

    boolean available(StorageTier tier) {
        return switch (tier) {
            case HOT -> hot.ping();
            case COLD -> cold.ping();
        };
    }

    @Override
    public void destroy() {
        hotClient.close();
        coldClient.close();
    }

    static String ttl(String column, Period retention) {
        if (retention.getDays() == 0) return "TTL " + column + " + INTERVAL " + retention.toTotalMonths() + " MONTH DELETE";
        if (retention.toTotalMonths() == 0) return "TTL " + column + " + INTERVAL " + retention.getDays() + " DAY DELETE";
        throw new IllegalArgumentException("Hot retention must be expressed in months or in days");
    }

    private static void validate(ClickHouseStorageProperties.Tier tier, String name) {
        if (tier == null || blank(tier.endpoint()) || blank(tier.database()) || blank(tier.username()) || tier.password() == null)
            throw new IllegalArgumentException("Configure the " + name + " ClickHouse endpoint, database, username and password");
        if (!tier.database().matches("[A-Za-z_][A-Za-z0-9_]{0,63}"))
            throw new IllegalArgumentException("Invalid " + name + " ClickHouse database name");
    }

    private static boolean blank(String value) { return value == null || value.isBlank(); }

    private static Client client(ClickHouseStorageProperties.Tier tier, Duration socketTimeout) {
        return new Client.Builder().addEndpoint(tier.endpoint()).setUsername(tier.username()).setPassword(tier.password())
                .setDefaultDatabase(tier.database()).setClientName("obs-statement-service").compressServerResponse(true)
                .setConnectTimeout(5, ChronoUnit.SECONDS).setSocketTimeout(socketTimeout.toMillis(), ChronoUnit.MILLIS)
                .setMaxConnections(32).build();
    }
}
