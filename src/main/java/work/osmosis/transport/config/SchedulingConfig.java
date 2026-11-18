package work.osmosis.transport.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * The background jobs: warming the drgl caches, the scrape-freshness check and the ETA recorders.
 * On unless {@code transport.scheduling.enabled=false}, which the tests set so a build never
 * fetches drgl.nl or the GTFS-RT feed, nor writes recordings into the checkout.
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "transport.scheduling.enabled", havingValue = "true", matchIfMissing = true)
public class SchedulingConfig {
}
