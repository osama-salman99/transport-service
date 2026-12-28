package work.osmosis.transport.config;

import java.time.Duration;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.CacheControl;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Leaflet, which draws the map, served from here (the files npm publishes as leaflet@1.9.4): the page runs no script
 * from another company's server. The folder carries the version, so the phone may keep the files for a year.
 */
@Configuration
class MapLibrary implements WebMvcConfigurer {

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        registry.addResourceHandler("/leaflet-1.9.4/**")
                .addResourceLocations("classpath:/static/leaflet-1.9.4/")
                .setCacheControl(CacheControl.maxAge(Duration.ofDays(365)).cachePublic().immutable());
    }
}
