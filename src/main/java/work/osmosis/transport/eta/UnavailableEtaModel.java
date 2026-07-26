package work.osmosis.transport.eta;

import org.springframework.stereotype.Component;

import java.util.OptionalInt;

/**
 * The default ETA model: no prediction yet. It is deliberately dumb — there is no trained model
 * until the recorder has accumulated enough history — so every ETA comes back empty and the board
 * shows "N/A". This exists so the full backend → API → frontend path is live and exercised now;
 * dropping in the real model later is a one-file change (add a {@code @Primary} {@link EtaModel}).
 */
@Component
public class UnavailableEtaModel implements EtaModel {

    @Override
    public OptionalInt predictSeconds(EtaFeatures features) {
        return OptionalInt.empty();
    }

    @Override
    public String name() {
        return "unavailable";
    }
}
