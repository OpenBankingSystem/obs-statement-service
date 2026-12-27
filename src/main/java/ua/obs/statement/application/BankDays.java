package ua.obs.statement.application;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

/** Bank operational days and statement periods are Europe/Kyiv calendar dates. */
public final class BankDays {
    public static final ZoneId ZONE = ZoneId.of("Europe/Kyiv");

    private BankDays() {}

    public static LocalDate dateOf(Instant instant) { return LocalDate.ofInstant(instant, ZONE); }
}
