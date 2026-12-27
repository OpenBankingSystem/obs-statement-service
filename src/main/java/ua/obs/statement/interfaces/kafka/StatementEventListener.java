package ua.obs.statement.interfaces.kafka;

import io.micrometer.core.instrument.MeterRegistry;
import java.util.ArrayList;
import java.util.List;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import ua.obs.statement.application.IngestionReport;
import ua.obs.statement.application.StatementIngestion;
import ua.obs.statement.domain.balance.DayBalance;
import ua.obs.statement.domain.operation.AccountOperation;
import ua.obs.statement.domain.storage.StorageTier;

/**
 * Two consumer groups read both bank-fact topics: one fills the hot tier, the other the
 * cold tier. A batch offset is committed only after its valid facts are stored and its
 * invalid records are quarantined; any failure retries the batch and storage deduplicates.
 */
@Component
class StatementEventListener {
    private final StatementIngestion ingestion;
    private final StatementEventDecoder decoder;
    private final StatementQuarantine quarantine;
    private final StatementIngestProperties properties;
    private final MeterRegistry meters;

    StatementEventListener(StatementIngestion ingestion, StatementIngestProperties properties, KafkaTemplate<String, byte[]> template,
                           MeterRegistry meters) {
        this.ingestion = ingestion;
        this.decoder = new StatementEventDecoder(properties.maxRecordBytes());
        this.quarantine = new StatementQuarantine(template, properties.quarantineTopic());
        this.properties = properties;
        this.meters = meters;
    }

    @KafkaListener(id = "statement-hot", topics = {"${statement.ingest.operations-topic}", "${statement.ingest.balances-topic}"},
            groupId = "${statement.ingest.hot.group}", autoStartup = "${statement.ingest.hot.enabled}")
    void hot(List<ConsumerRecord<String, byte[]>> records) { handle(StorageTier.HOT, records); }

    @KafkaListener(id = "statement-cold", topics = {"${statement.ingest.operations-topic}", "${statement.ingest.balances-topic}"},
            groupId = "${statement.ingest.cold.group}", autoStartup = "${statement.ingest.cold.enabled}")
    void cold(List<ConsumerRecord<String, byte[]>> records) { handle(StorageTier.COLD, records); }

    private void handle(StorageTier tier, List<ConsumerRecord<String, byte[]>> records) {
        List<AccountOperation> operations = new ArrayList<>();
        List<ConsumerRecord<String, byte[]>> operationSources = new ArrayList<>();
        List<DayBalance> balances = new ArrayList<>();
        List<ConsumerRecord<String, byte[]>> balanceSources = new ArrayList<>();
        List<StatementQuarantine.Item> rejected = new ArrayList<>();
        for (ConsumerRecord<String, byte[]> record : records) {
            if (record.topic().equals(properties.operationsTopic())) {
                StatementEventDecoder.Result<AccountOperation> result = decoder.operation(record.value());
                if (result.value() == null) rejected.add(new StatementQuarantine.Item(record, result.rejection()));
                else {
                    operations.add(result.value());
                    operationSources.add(record);
                }
            } else if (record.topic().equals(properties.balancesTopic())) {
                StatementEventDecoder.Result<DayBalance> result = decoder.balance(record.value());
                if (result.value() == null) rejected.add(new StatementQuarantine.Item(record, result.rejection()));
                else {
                    balances.add(result.value());
                    balanceSources.add(record);
                }
            } else {
                rejected.add(new StatementQuarantine.Item(record, "UNEXPECTED_TOPIC"));
            }
        }
        IngestionReport operationReport = ingestion.ingestOperations(tier, operations);
        IngestionReport balanceReport = ingestion.ingestBalances(tier, balances);
        for (IngestionReport.Rejection rejection : operationReport.rejected())
            rejected.add(new StatementQuarantine.Item(operationSources.get(rejection.index()), rejection.code()));
        for (IngestionReport.Rejection rejection : balanceReport.rejected())
            rejected.add(new StatementQuarantine.Item(balanceSources.get(rejection.index()), rejection.code()));
        quarantine.publish(tier, rejected);
        meters.counter("obs.statement.operations.stored", "tier", tier.name()).increment(operationReport.accepted());
        meters.counter("obs.statement.balances.stored", "tier", tier.name()).increment(balanceReport.accepted());
        for (StatementQuarantine.Item item : rejected)
            meters.counter("obs.statement.records.quarantined", "tier", tier.name(), "code", item.code()).increment();
    }
}
