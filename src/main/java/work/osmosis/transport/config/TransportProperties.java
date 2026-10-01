package work.osmosis.transport.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import work.osmosis.transport.model.Stop;
import work.osmosis.transport.model.Trip;

import java.util.List;

@ConfigurationProperties(prefix = "transport")
public class TransportProperties {

    private Drgl drgl = new Drgl();
    private List<Stop> stops = List.of();
    private List<Trip> trips = List.of();
    /** Operator prefix of the GTFS-RT trip ids to keep, e.g. "OP". */
    private String trackedOperator = "OP";
    private List<String> trackedLines = List.of();
    private long panelCacheMs = 12_000;
    private int maxResults = 12;

    public static class Drgl {
        private String baseUrl;

        public String getBaseUrl() { return baseUrl; }
        public void setBaseUrl(String baseUrl) { this.baseUrl = baseUrl; }
    }

    public Stop stopByCode(String code) {
        return stops.stream().filter(s -> s.code().equals(code)).findFirst().orElse(null);
    }

    public Trip tripById(String id) {
        return trips.stream().filter(t -> t.id().equals(id)).findFirst().orElse(null);
    }

    public Drgl getDrgl() { return drgl; }
    public void setDrgl(Drgl drgl) { this.drgl = drgl; }

    public List<Stop> getStops() { return stops; }
    public void setStops(List<Stop> stops) { this.stops = stops; }

    public List<Trip> getTrips() { return trips; }
    public void setTrips(List<Trip> trips) { this.trips = trips; }

    public String getTrackedOperator() { return trackedOperator; }
    public void setTrackedOperator(String trackedOperator) { this.trackedOperator = trackedOperator; }

    public List<String> getTrackedLines() { return trackedLines; }
    public void setTrackedLines(List<String> trackedLines) { this.trackedLines = trackedLines; }

    public long getPanelCacheMs() { return panelCacheMs; }
    public void setPanelCacheMs(long panelCacheMs) { this.panelCacheMs = panelCacheMs; }

    public int getMaxResults() { return maxResults; }
    public void setMaxResults(int maxResults) { this.maxResults = maxResults; }
}
