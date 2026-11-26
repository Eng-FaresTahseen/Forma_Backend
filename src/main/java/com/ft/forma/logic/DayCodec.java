package com.ft.forma.logic;

import java.time.DayOfWeek;
import java.time.LocalDate;

/**
 * The API numbers weekdays 0 = Saturday ... 6 = Friday.
 * java.time numbers them 1 = Monday ... 7 = Sunday. Convert ONLY at the API edge.
 */
public final class DayCodec {

    private DayCodec() {}

    /** ISO weekday (1 = Mon .. 7 = Sun) to API day number (0 = Sat .. 6 = Fri). */
    public static int toServer(int isoWeekday) {
        return (isoWeekday + 1) % 7;
    }

    /** API day number (0 = Sat .. 6 = Fri) to ISO weekday (1 = Mon .. 7 = Sun). */
    public static int toIso(int dayNumber) {
        return switch (dayNumber) {
            case 0 -> 6;
            case 1 -> 7;
            default -> dayNumber - 1;
        };
    }

    public static int toServer(DayOfWeek d) {
        return toServer(d.getValue());
    }

    public static int toServer(LocalDate date) {
        return toServer(date.getDayOfWeek().getValue());
    }

    /** The Monday of the week (Monday..Sunday) that contains {@code d}. */
    public static LocalDate mondayOf(LocalDate d) {
        return d.minusDays(d.getDayOfWeek().getValue() - 1L);
    }
}
