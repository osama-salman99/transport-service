package work.osmosis.transport.model;

public record Departure(
        String stopCode,
        String stopName,
        String scheduledTime,
        String expectedTime,
        int delayMinutes,
        String lineNumber,
        String destination,
        /** Which platform the bus leaves from, e.g. "Perron I". Only stops with numbered
            platforms (Heuvelstad Station) supply one; "" everywhere else. */
        String platform,
        /** "EXPRESS" (red buses) or "OP" (blue buses) — matches the real livery. */
        String livery,
        int minutesUntil,
        /** Absolute expected-departure instant in epoch millis. The frontend floors this and
            the current wall clock to the minute and subtracts, so the countdown can never
            disagree with the on-screen clock (a plain second-truncated diff went off by one). */
        long expectedEpochMs,
        String journeyId,
        String journeyDate,
        /** Model-predicted whole-minutes until the bus reaches this stop, from its live location.
            null when there is no live vehicle or no trained model yet — the UI renders that as
            "N/A". Serialised as JSON null so the frontend can tell "no prediction" from a real 0. */
        Integer etaMinutes
) {}
