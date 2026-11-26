package com.ft.forma.logic;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.List;
import java.util.TreeSet;

/**
 * Streak rule (identical to the app's offline version): a session continues
 * the streak when the gap to the previous session is at most 2 calendar days.
 * The streak is 0 when the last session is more than 2 days before today.
 */
public final class StatsCalculator {

    private StatsCalculator() {}

    public static int streak(Collection<LocalDate> sessionDays, LocalDate today) {
        if (sessionDays.isEmpty()) return 0;
        List<LocalDate> days = new TreeSet<>(sessionDays).descendingSet().stream().toList();
        if (ChronoUnit.DAYS.between(days.get(0), today) > 2) return 0;
        int streak = 1;
        for (int i = 1; i < days.size(); i++) {
            long gap = ChronoUnit.DAYS.between(days.get(i), days.get(i - 1));
            if (gap > 2) break;
            streak++;
        }
        return streak;
    }

    /**
     * The user's calendar day of a session: the day the app sent, or (for old rows that
     * have none) the instant shifted by the user's UTC offset.
     */
    public static LocalDate localDate(LocalDate logDate, Instant performedAt, int offsetMinutes) {
        if (logDate != null) return logDate;
        return performedAt.atOffset(ZoneOffset.ofTotalSeconds(offsetMinutes * 60)).toLocalDate();
    }

    /** Burned kcal estimate: MET 5.5 x body weight (kg) x hours. */
    public static int burnedKcal(double bodyWeightKg, long totalSeconds) {
        return (int) Math.round(5.5 * bodyWeightKg * (totalSeconds / 3600.0));
    }
}
