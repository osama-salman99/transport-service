package work.osmosis.transport.service;

import org.springframework.stereotype.Service;
import work.osmosis.transport.eta.EtaFeatures;
import work.osmosis.transport.eta.EtaModel;
import work.osmosis.transport.model.VehicleInfo;

import java.util.Map;
import java.util.OptionalInt;
import java.util.stream.Collectors;

/**
 * Turns a departure into a model ETA. It pairs the journey with its live vehicle (from the
 * GTFS-RT feed), hands the assembled {@link EtaFeatures} to the {@link EtaModel}, and returns a
 * whole-minutes ETA — or {@code null} when the model has no prediction (which, until a model is
 * trained, is always: the board then shows "N/A").
 */
@Service
public class EtaService {

    private final GtfsRtService gtfs;
    private final EtaModel model;

    // The vehicle feed is shared by every departure on a board; snapshot it into a trip->vehicle
    // map once and reuse for ~2s so a 12-row board doesn't rebuild the map 12 times.
    private volatile Map<String, VehicleInfo> byTrip = Map.of();
    private volatile long mapExpiry = 0;

    public EtaService(GtfsRtService gtfs, EtaModel model) {
        this.gtfs = gtfs;
        this.model = model;
    }

    /** Predicted whole-minutes until this journey reaches the stop, or null when unavailable. */
    public Integer etaMinutes(String journeyId, String stopCode, String lineNumber,
                              int delayMinutes, long scheduledEpochMs) {
        VehicleInfo v = vehiclesByTrip().get(journeyId);
        EtaFeatures f = new EtaFeatures(
                journeyId, stopCode, lineNumber,
                v != null,
                v != null ? v.latitude() : Double.NaN,
                v != null ? v.longitude() : Double.NaN,
                v != null ? v.speed() : Double.NaN,
                delayMinutes, scheduledEpochMs, System.currentTimeMillis());

        OptionalInt seconds = model.predictSeconds(f);
        return seconds.isEmpty() ? null : Math.max(0, Math.round(seconds.getAsInt() / 60f));
    }

    /** Which model is answering, for status/telemetry. */
    public String modelName() {
        return model.name();
    }

    private Map<String, VehicleInfo> vehiclesByTrip() {
        long now = System.currentTimeMillis();
        if (now >= mapExpiry) {
            byTrip = gtfs.getTrackedVehicles().stream()
                    .collect(Collectors.toMap(VehicleInfo::tripId, v -> v, (a, b) -> a));
            mapExpiry = now + 2_000;
        }
        return byTrip;
    }
}
