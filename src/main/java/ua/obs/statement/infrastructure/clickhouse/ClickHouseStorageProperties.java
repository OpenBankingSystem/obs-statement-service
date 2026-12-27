package ua.obs.statement.infrastructure.clickhouse;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Hot and cold tiers are separate ClickHouse servers or at least separate databases. */
@ConfigurationProperties("statement.storage")
public record ClickHouseStorageProperties(Tier hot, Tier cold, boolean migrate, Duration timeout, Duration exportTimeout) {
    public record Tier(String endpoint, String database, String username, String password) {}
}
