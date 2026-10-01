package work.osmosis.transport.model;

public record Departure(
        String stopCode,
        String stopName,
        String scheduledTime,
        String expectedTime,
        int delayMinutes,
        String lineNumber,
        String destination,
        /** Which platform it leaves from, e.g. "Perron C". Only stops with numbered
            platforms (the Lindelaan bus station, Molendijk) supply one; "" everywhere else. */
        String platform,
        /** "TRAM", "BUS" or "METRO", from drgl's own label — trams and buses get their own colour. */
        String mode,
        /** Name of the stop you would get off at, for trips that show it; "" when unknown. */
        String alightName,
        /** Absolute expected-departure instant in epoch millis. The frontend floors this and
            the current wall clock to the minute and subtracts, so the countdown can never
            disagree with the on-screen clock (a plain second-truncated diff went off by one). */
        long expectedEpochMs,
        String journeyId,
        String journeyDate,
        /** Model-predicted whole-minutes until the bus reaches this stop, from its live location.
            null when there is no live vehicle or no trained model yet — the UI renders that as
            "N/A". Serialised as JSON null so the frontend can tell "no prediction" from a real 0. */
        Integer etaMinutes,
        /** Timetabled minutes from boarding to getting off, from the journey's stop times;
            null when unknown. */
        Integer rideMinutes
) {}
