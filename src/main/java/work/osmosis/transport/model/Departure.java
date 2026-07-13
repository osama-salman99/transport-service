package work.osmosis.transport.model;

public record Departure(
        String scheduledTime,
        String expectedTime,
        int delayMinutes,
        String lineNumber,
        String destination,
        int minutesUntil,
        String journeyId,
        String journeyDate,
        // Arrival at the chosen destination stop. Null when the journey does not
        // report a time there (e.g. it terminates at that stop, so drgl's departure
        // panel never lists it) — the UI shows the ride without a fake arrival.
        String arrivalTime,
        Integer rideMinutes
) {}
