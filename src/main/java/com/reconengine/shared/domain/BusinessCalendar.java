package com.reconengine.shared.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

/** UPI settles in Indian business days, so every business date in the system is an IST calendar date. */
public final class BusinessCalendar {

    public static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    private BusinessCalendar() {}

    public static LocalDate businessDateOf(Instant instant) {
        return LocalDate.ofInstant(instant, IST);
    }

    public static Instant startOf(LocalDate businessDate) {
        return businessDate.atStartOfDay(IST).toInstant();
    }
}
