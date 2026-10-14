package work.osmosis.transport.health;

import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.stereotype.Component;
import work.osmosis.transport.service.OvapiService;

/**
 * Surfaces drgl scrape freshness on {@code /actuator/health} as a {@code drgl} component.
 *
 * <p>A drgl markup change can keep the last snapshot serving as HTTP 200 while the board
 * quietly empties — indistinguishable from a genuinely quiet evening, with nothing to alert
 * on. This reports how long ago a real scrape last succeeded so a break is visible.
 *
 * <p>Deliberately reports {@link Health#up() UP} even when stale: the vps-health deployer
 * treats a non-UP {@code /actuator/health} as a failed deploy and auto-rolls-back, so letting
 * a drgl outage mark the service DOWN would roll back a perfectly good build. The
 * {@code stale} detail (and the WARN log in OvapiService) carry the signal instead.
 */
@Component
public class DrglHealthIndicator implements HealthIndicator {

    private final OvapiService ovapi;

    public DrglHealthIndicator(OvapiService ovapi) {
        this.ovapi = ovapi;
    }

    @Override
    public Health health() {
        return Health.up()
                .withDetail("lastGoodScrapeAgeSeconds", ovapi.msSinceLastGoodScrape() / 1000)
                .withDetail("stale", ovapi.isScrapeStale())
                .withDetail("feedDown", ovapi.isFeedDown())
                .build();
    }
}
