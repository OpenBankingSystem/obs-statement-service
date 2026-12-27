package ua.obs.statement.application;

import java.util.List;

/** Result of one ingestion batch; rejection indexes refer to the submitted list. */
public record IngestionReport(int accepted, List<Rejection> rejected) {
    public record Rejection(int index, String code) {}

    public IngestionReport {
        rejected = List.copyOf(rejected);
    }
}
