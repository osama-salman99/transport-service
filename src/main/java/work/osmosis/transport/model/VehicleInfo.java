package work.osmosis.transport.model;

public record VehicleInfo(
        String tripId,
        String lineNumber,
        double latitude,
        double longitude,
        float bearing,
        float speed
) {}
