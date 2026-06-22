package work.osmosis.transport.model;

public record Departure(
        String scheduledTime,
        String expectedTime,
        int delayMinutes,
        String lineNumber,
        String destination,
        int minutesUntil,
        String journeyId,
        String journeyDate
) {}
