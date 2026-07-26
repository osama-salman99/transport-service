package work.osmosis.transport.eta;

import java.util.OptionalInt;

/**
 * Predicts seconds-until-arrival at a stop from a bus's live location. This is the single seam the
 * trained model plugs into: add a new {@code @Component @Primary} implementation once the recorder
 * (see {@code TelemetryRecorder}) has gathered enough data to train on. Until then
 * {@link UnavailableEtaModel} is the only bean and returns empty, so the whole pipeline runs and
 * the UI shows "N/A".
 */
public interface EtaModel {

    /** Predicted seconds until the bus reaches the stop, or empty when no prediction is available. */
    OptionalInt predictSeconds(EtaFeatures features);

    /** Short identifier of the live model, for logs/telemetry. */
    default String name() {
        return getClass().getSimpleName();
    }
}
