package ua.obs.statement.infrastructure.clickhouse;

import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.stereotype.Component;
import ua.obs.statement.domain.storage.StorageTier;

/** Readiness requires both tiers; statements of either period range must be servable. */
@Component("clickHouseHealthIndicator")
class ClickHouseHealthIndicator implements HealthIndicator {
    private final ClickHouseStatementStorage storage;

    ClickHouseHealthIndicator(ClickHouseStatementStorage storage) { this.storage = storage; }

    @Override
    public Health health() {
        boolean hot = storage.available(StorageTier.HOT);
        boolean cold = storage.available(StorageTier.COLD);
        Health.Builder builder = hot && cold ? Health.up() : Health.down();
        return builder.withDetail("hot", hot ? "UP" : "DOWN").withDetail("cold", cold ? "UP" : "DOWN").build();
    }
}
