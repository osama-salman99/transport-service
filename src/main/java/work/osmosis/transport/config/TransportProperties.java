package work.osmosis.transport.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import work.osmosis.transport.model.Stop;

import java.util.List;

@ConfigurationProperties(prefix = "transport")
public class TransportProperties {

    private Drgl drgl = new Drgl();
    private List<Stop> stops = List.of();
    private List<Integer> trackedLines = List.of();
    private List<Integer> expressLines = List.of();
    private long panelCacheMs = 12_000;
    private int maxResults = 12;
    /** The stop that "towards Heuvelstad Station" is measured against. */
    private String stationCode;

    public static class Drgl {
        private String baseUrl;

        public String getBaseUrl() { return baseUrl; }
        public void setBaseUrl(String baseUrl) { this.baseUrl = baseUrl; }
    }

    public Stop stopByCode(String code) {
        return stops.stream().filter(s -> s.code().equals(code)).findFirst().orElse(null);
    }

    /**
     * Which livery a line's buses actually wear. Express runs red buses and red line
     * badges; the rest of the OP lines are blue — as printed on the stop sign itself.
     */
    public String liveryOf(String lineNumber) {
        try {
            return expressLines.contains(Integer.parseInt(lineNumber)) ? "EXPRESS" : "OP";
        } catch (NumberFormatException e) {
            return "OP";
        }
    }

    public Drgl getDrgl() { return drgl; }
    public void setDrgl(Drgl drgl) { this.drgl = drgl; }

    public List<Stop> getStops() { return stops; }
    public void setStops(List<Stop> stops) { this.stops = stops; }

    public List<Integer> getTrackedLines() { return trackedLines; }
    public void setTrackedLines(List<Integer> trackedLines) { this.trackedLines = trackedLines; }

    public List<Integer> getExpressLines() { return expressLines; }
    public void setExpressLines(List<Integer> expressLines) { this.expressLines = expressLines; }

    public long getPanelCacheMs() { return panelCacheMs; }
    public void setPanelCacheMs(long panelCacheMs) { this.panelCacheMs = panelCacheMs; }

    public int getMaxResults() { return maxResults; }
    public void setMaxResults(int maxResults) { this.maxResults = maxResults; }

    public String getStationCode() { return stationCode; }
    public void setStationCode(String stationCode) { this.stationCode = stationCode; }
}
