package ua.obs.statement.infrastructure.clickhouse;

import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.command.CommandResponse;
import com.clickhouse.client.api.data_formats.ClickHouseBinaryFormatReader;
import com.clickhouse.client.api.query.QueryResponse;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/**
 * Applies versioned classpath DDL once per database. Checksums cover the template before
 * placeholder substitution, so tier-specific values such as the hot TTL stay configurable.
 * Statements must be idempotent because replicas may migrate concurrently.
 */
final class ClickHouseMigrator {
    private static final Pattern FILE = Pattern.compile("V([1-9][0-9]{0,4})__([a-z0-9_]+)\\.sql");
    private static final Pattern PLACEHOLDER = Pattern.compile("\\$\\{([a-z_]+)}");
    private final String location;

    ClickHouseMigrator(String location) { this.location = location; }

    void migrate(Client client, Duration timeout, Map<String, String> placeholders) {
        execute(client, timeout, "CREATE TABLE IF NOT EXISTS schema_migrations (version UInt32, description String, "
                + "checksum String, applied_at DateTime64(3, 'UTC')) ENGINE = MergeTree ORDER BY version", Map.of());
        Map<Integer, String> applied = applied(client, timeout);
        for (Map.Entry<Integer, Migration> entry : migrations().entrySet()) {
            Migration migration = entry.getValue();
            String recorded = applied.get(entry.getKey());
            if (recorded != null) {
                if (!recorded.equals(migration.checksum()))
                    throw new IllegalStateException("ClickHouse migration V" + entry.getKey() + " changed after it was applied");
                continue;
            }
            for (String statement : substitute(migration.template(), placeholders).split(";\\s*(?:\\R|$)")) {
                if (!statement.isBlank()) execute(client, timeout, statement.strip(), Map.of());
            }
            Map<String, Object> record = new HashMap<>();
            record.put("version", entry.getKey());
            record.put("description", migration.description());
            record.put("checksum", migration.checksum());
            execute(client, timeout, "INSERT INTO schema_migrations SELECT {version:UInt32}, {description:String}, "
                    + "{checksum:String}, now64(3)", record);
        }
    }

    private Map<Integer, Migration> migrations() {
        TreeMap<Integer, Migration> migrations = new TreeMap<>();
        try {
            for (Resource resource : new PathMatchingResourcePatternResolver().getResources(location)) {
                String name = resource.getFilename();
                Matcher matcher = name == null ? null : FILE.matcher(name);
                if (matcher == null || !matcher.matches()) throw new IllegalStateException("Invalid ClickHouse migration name " + name);
                String template;
                try (InputStream input = resource.getInputStream()) {
                    template = new String(input.readAllBytes(), StandardCharsets.UTF_8);
                }
                Migration previous = migrations.put(Integer.parseInt(matcher.group(1)),
                        new Migration(matcher.group(2), template, sha256(template)));
                if (previous != null) throw new IllegalStateException("Duplicate ClickHouse migration version " + matcher.group(1));
            }
        } catch (IOException exception) {
            throw new IllegalStateException("ClickHouse migrations are unreadable", exception);
        }
        return migrations;
    }

    private static String substitute(String template, Map<String, String> placeholders) {
        Matcher matcher = PLACEHOLDER.matcher(template);
        StringBuilder result = new StringBuilder();
        while (matcher.find()) {
            String value = placeholders.get(matcher.group(1));
            if (value == null) throw new IllegalStateException("Missing ClickHouse migration placeholder " + matcher.group(1));
            matcher.appendReplacement(result, Matcher.quoteReplacement(value));
        }
        matcher.appendTail(result);
        return result.toString();
    }

    private static Map<Integer, String> applied(Client client, Duration timeout) {
        Map<Integer, String> applied = new HashMap<>();
        try (QueryResponse response = client.query("SELECT toInt32(version) AS version, any(checksum) AS checksum "
                + "FROM schema_migrations GROUP BY version").get(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
            ClickHouseBinaryFormatReader reader = client.newBinaryFormatReader(response);
            while (reader.hasNext()) {
                reader.next();
                applied.put(reader.getInteger("version"), reader.getString("checksum"));
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("ClickHouse migration interrupted", exception);
        } catch (Exception exception) {
            throw new IllegalStateException("ClickHouse migration state is unreadable", exception);
        }
        return applied;
    }

    private static void execute(Client client, Duration timeout, String sql, Map<String, Object> parameters) {
        try (CommandResponse response = client.execute(sql, parameters).get(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
            response.getMetrics();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("ClickHouse migration interrupted", exception);
        } catch (Exception exception) {
            throw new IllegalStateException("ClickHouse migration failed", exception);
        }
    }

    private static String sha256(String value) {
        try {
            return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private record Migration(String description, String template, String checksum) {}
}
