package com.ft.forma.dto.workout;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** One finished session, read from workout_logs (many rows per session collapse into one). */
public record SessionRow(
        UUID sessionId,
        LocalDate logDate,
        Instant performedAt,
        Integer durationSeconds
) {}
