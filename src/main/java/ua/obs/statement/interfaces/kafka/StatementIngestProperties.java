package ua.obs.statement.interfaces.kafka;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Each tier consumes both topics with its own consumer group, so one tier never blocks the other. */
@ConfigurationProperties("statement.ingest")
public record StatementIngestProperties(String operationsTopic, String balancesTopic, String quarantineTopic, int maxRecordBytes,
                                     Tier hot, Tier cold) {
    public record Tier(boolean enabled, String group) {}
}
