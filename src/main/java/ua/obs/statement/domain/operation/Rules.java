package ua.obs.statement.domain.operation;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** Lexical rules for bank facts. Checks never throw. */
public final class Rules {
    public static final LocalDate EARLIEST_DATE = LocalDate.of(2000, 1, 1);
    /** Upper bound of the ClickHouse Date type. */
    public static final LocalDate LATEST_DATE = LocalDate.of(2149, 6, 6);
    public static final Instant EARLIEST_INSTANT = Instant.parse("2000-01-01T00:00:00Z");

    private Rules() {}

    public static UUID canonicalUuid(String value) {
        if (value == null || value.length() != 36) return null;
        try {
            UUID parsed = UUID.fromString(value);
            return parsed.toString().equals(value) && parsed.variant() == 2 ? parsed : null;
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    public static boolean text(String value, int maxLength) {
        return value != null && !value.isBlank() && value.length() <= maxLength
                && value.codePoints().noneMatch(Character::isISOControl);
    }

    public static boolean token(String value, int maxLength) {
        return text(value, maxLength) && value.codePoints().noneMatch(Character::isWhitespace);
    }

    public static boolean date(LocalDate value) {
        return value != null && !value.isBefore(EARLIEST_DATE) && !value.isAfter(LATEST_DATE);
    }
}
