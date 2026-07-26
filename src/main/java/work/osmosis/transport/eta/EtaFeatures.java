package work.osmosis.transport.eta;

/**
 * Everything a live-location ETA model may use to predict when a bus reaches a stop. Assembled
 * per departure from the live GTFS-RT vehicle feed and the schedule; a model uses whatever subset
 * it needs. When {@code hasVehicle} is false the bus isn't being tracked yet, so the coordinate/
 * speed fields are NaN and most models will decline to predict.
 */
public record EtaFeatures(
        String journeyId,
        String stopCode,
        String lineNumber,
        boolean hasVehicle,
        double vehicleLat,
        double vehicleLon,
        double vehicleSpeed,
        int delayMinutes,
        long scheduledEpochMs,
        long nowEpochMs
) {}
