package work.osmosis.transport.config;

import java.time.Duration;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.ClientHttpRequestFactorySettings;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.CacheControl;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class AppConfig implements WebMvcConfigurer {

    @Bean
    public RestTemplate restTemplate() {
        // Give it timeouts, or a black-holed gtfs.ovapi.nl (accepts the connection, never
        // responds) hangs the calling Tomcat worker forever; with the map polling /api/vehicles
        // every 2s the thread pool exhausts and the whole board stops responding. The GTFS-RT
        // feed and the drgl proxy are both fast, so 10s connect / 15s read never cut a real call.
        ClientHttpRequestFactorySettings settings = ClientHttpRequestFactorySettings.defaults()
                .withConnectTimeout(Duration.ofSeconds(10))
                .withReadTimeout(Duration.ofSeconds(15));
        return new RestTemplate(ClientHttpRequestFactoryBuilder.detect().build(settings));
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        // HTML must revalidate every time; JS/CSS/images can cache normally
        registry.addResourceHandler("/*.html")
                .addResourceLocations("classpath:/static/")
                .setCacheControl(CacheControl.noCache());
        registry.addResourceHandler("/**")
                .addResourceLocations("classpath:/static/");
    }
}
