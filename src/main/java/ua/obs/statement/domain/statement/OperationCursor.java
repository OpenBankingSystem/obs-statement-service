package ua.obs.statement.domain.statement;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.Collectors;
import ua.obs.statement.domain.StatementProblem;
import ua.obs.statement.domain.account.AccountId;
import ua.obs.statement.domain.account.StatementAccount;
import ua.obs.statement.domain.operation.Direction;

/** Keyset position in statement order, bound to the account, period and direction it was issued for. */
public record OperationCursor(LocalDate bookingDate, Instant occurredAt, String bankOperationId, String fingerprint) {
    private static final String VERSION = "1";

    public OperationCursor {
        if (bookingDate == null || occurredAt == null || bankOperationId == null || fingerprint == null)
            throw StatementProblem.invalid("INVALID_PAGE_TOKEN");
    }

    public static String fingerprint(AccountId account, StatementPeriod period, Direction direction) {
        return digest(account + "|" + period.from() + "|" + period.to() + "|" + (direction == null ? "ALL" : direction.name()));
    }

    public static String fingerprint(List<StatementAccount> accounts, StatementPeriod period, Direction direction, Boolean internal) {
        String scope = accounts.stream().map(account -> account.id().toString()).sorted().collect(Collectors.joining(","));
        return digest("companies|" + scope + "|" + period.from() + "|" + period.to() + "|" + direction + "|" + internal);
    }

    private static String digest(String canonical) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 16);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    public String encode() {
        long micros = Math.addExact(Math.multiplyExact(occurredAt.getEpochSecond(), 1_000_000L), occurredAt.getNano() / 1_000L);
        String id = Base64.getUrlEncoder().withoutPadding().encodeToString(bankOperationId.getBytes(StandardCharsets.UTF_8));
        String raw = VERSION + "|" + bookingDate.toEpochDay() + "|" + micros + "|" + id + "|" + fingerprint;
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.US_ASCII));
    }

    public static OperationCursor decode(String token, String expectedFingerprint) {
        if (token == null || token.isEmpty() || token.length() > 1024) throw StatementProblem.invalid("INVALID_PAGE_TOKEN");
        try {
            String raw = new String(Base64.getUrlDecoder().decode(token), StandardCharsets.US_ASCII);
            String[] parts = raw.split("\\|", -1);
            if (parts.length != 5 || !VERSION.equals(parts[0]) || !expectedFingerprint.equals(parts[4]))
                throw StatementProblem.invalid("INVALID_PAGE_TOKEN");
            long micros = Long.parseLong(parts[2]);
            return new OperationCursor(LocalDate.ofEpochDay(Long.parseLong(parts[1])),
                    Instant.ofEpochSecond(Math.floorDiv(micros, 1_000_000L), Math.floorMod(micros, 1_000_000L) * 1_000L),
                    new String(Base64.getUrlDecoder().decode(parts[3]), StandardCharsets.UTF_8), parts[4]);
        } catch (IllegalArgumentException | ArithmeticException | DateTimeException exception) {
            throw StatementProblem.invalid("INVALID_PAGE_TOKEN");
        }
    }
}
