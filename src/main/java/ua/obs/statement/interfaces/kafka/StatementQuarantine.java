package ua.obs.statement.interfaces.kafka;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import ua.obs.statement.domain.storage.StorageTier;

/**
 * Invalid records are copied byte-for-byte to the quarantine topic with the rejection code
 * and origin; nothing is silently discarded. A failed copy fails the batch so it is retried.
 */
final class StatementQuarantine {
    static final String REJECTION = "obs-statement-rejection";
    static final String ORIGIN = "obs-statement-origin";
    static final String TIER = "obs-statement-tier";
    private static final Logger LOG = LoggerFactory.getLogger(StatementQuarantine.class);
    private final KafkaTemplate<String, byte[]> template;
    private final String topic;

    StatementQuarantine(KafkaTemplate<String, byte[]> template, String topic) {
        this.template = template;
        this.topic = topic;
    }

    record Item(ConsumerRecord<String, byte[]> record, String code) {}

    void publish(StorageTier tier, List<Item> items) {
        if (items.isEmpty()) return;
        List<CompletableFuture<SendResult<String, byte[]>>> sends = new ArrayList<>(items.size());
        try {
            for (Item item : items) {
                ConsumerRecord<String, byte[]> source = item.record();
                ProducerRecord<String, byte[]> copy = new ProducerRecord<>(topic, null, source.key(),
                        source.value() == null ? new byte[0] : source.value());
                copy.headers().add(REJECTION, item.code().getBytes(StandardCharsets.US_ASCII));
                copy.headers().add(ORIGIN, (source.topic() + "-" + source.partition() + "@" + source.offset()).getBytes(StandardCharsets.UTF_8));
                copy.headers().add(TIER, tier.name().getBytes(StandardCharsets.US_ASCII));
                sends.add(template.send(copy));
            }
            CompletableFuture.allOf(sends.toArray(CompletableFuture[]::new)).get(30, TimeUnit.SECONDS);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("STATEMENT_QUARANTINE_INTERRUPTED");
        } catch (Exception exception) {
            Throwable cause = exception.getCause() == null ? exception : exception.getCause();
            LOG.warn("Statement quarantine failed for tier {}: {}", tier, cause.getClass().getName());
            throw new IllegalStateException("STATEMENT_QUARANTINE_UNAVAILABLE");
        }
    }
}
