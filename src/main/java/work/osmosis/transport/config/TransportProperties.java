package work.osmosis.transport.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import work.osmosis.transport.model.Stop;

import java.util.List;

@ConfigurationProperties(prefix = "transport")
public class TransportProperties {

    private Drgl drgl = new Drgl();
    private List<Stop> stops = List.of();
    private List<Integer> trackedLines = List.of();
    private long panelCacheMs = 12_000;
    private int maxResults = 6;
    private String defaultFrom;
    private String defaultTo;

    public static class Drgl {
        private String baseUrl;

        public String getBaseUrl() { return baseUrl; }
        public void setBaseUrl(String baseUrl) { this.baseUrl = baseUrl; }
    }

    public Stop stopByCode(String code) {
        return stops.stream().filter(s -> s.code().equals(code)).findFirst().orElse(null);
    }

    public Drgl getDrgl() { return drgl; }
    public void setDrgl(Drgl drgl) { this.drgl = drgl; }

    public List<Stop> getStops() { return stops; }
    public void setStops(List<Stop> stops) { this.stops = stops; }

    public List<Integer> getTrackedLines() { return trackedLines; }
    public void setTrackedLines(List<Integer> trackedLines) { this.trackedLines = trackedLines; }

    public long getPanelCacheMs() { return panelCacheMs; }
    public void setPanelCacheMs(long panelCacheMs) { this.panelCacheMs = panelCacheMs; }

    public int getMaxResults() { return maxResults; }
    public void setMaxResults(int maxResults) { this.maxResults = maxResults; }

    public String getDefaultFrom() { return defaultFrom; }
    public void setDefaultFrom(String defaultFrom) { this.defaultFrom = defaultFrom; }

    public String getDefaultTo() { return defaultTo; }
    public void setDefaultTo(String defaultTo) { this.defaultTo = defaultTo; }
}
