package work.osmosis.transport.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.ZoneId;

/**
 * The server's settings. The stops and trips are not here: they live in the database and are
 * edited on the settings page (see {@link work.osmosis.transport.service.TripStore}).
 */
@ConfigurationProperties(prefix = "transport")
public class TransportProperties {

    private Drgl drgl = new Drgl();
    private long panelCacheMs = 12_000;
    private int maxResults = 12;
    /** The time zone the departure times are in (TRANSPORT_TIME_ZONE); blank: the server's own. */
    private String timeZone = "";
    /** How the app introduces itself to the sites it reads (TRANSPORT_USER_AGENT). */
    private String userAgent = "transport-board/1.0";
    /** The live vehicle positions feed, GTFS-RT (TRANSPORT_GTFS_RT_URL). */
    private String gtfsRtUrl = "https://gtfs.ovapi.nl/nl/vehiclePositions.pb";

    public static class Drgl {
        private String baseUrl;

        public String getBaseUrl() { return baseUrl; }
        public void setBaseUrl(String baseUrl) { this.baseUrl = baseUrl; }
    }

    /** {@link #timeZone} as a zone, the server's own when it is blank. */
    public ZoneId zone() {
        return timeZone == null || timeZone.isBlank() ? ZoneId.systemDefault() : ZoneId.of(timeZone.trim());
    }

    public Drgl getDrgl() { return drgl; }
    public void setDrgl(Drgl drgl) { this.drgl = drgl; }

    public long getPanelCacheMs() { return panelCacheMs; }
    public void setPanelCacheMs(long panelCacheMs) { this.panelCacheMs = panelCacheMs; }

    public int getMaxResults() { return maxResults; }
    public void setMaxResults(int maxResults) { this.maxResults = maxResults; }

    public String getTimeZone() { return timeZone; }
    public void setTimeZone(String timeZone) { this.timeZone = timeZone; }

    public String getUserAgent() { return userAgent; }
    public void setUserAgent(String userAgent) { this.userAgent = userAgent; }

    public String getGtfsRtUrl() { return gtfsRtUrl; }
    public void setGtfsRtUrl(String gtfsRtUrl) { this.gtfsRtUrl = gtfsRtUrl; }
}
