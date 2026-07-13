package work.osmosis.transport.model;

public record Departure(
        String stopCode,
        String stopName,
        String scheduledTime,
        String expectedTime,
        int delayMinutes,
        String lineNumber,
        String destination,
        /** "EXPRESS" (red buses) or "OP" (blue buses) — matches the real livery. */
        String livery,
        int minutesUntil,
        String journeyId,
        String journeyDate
) {}
