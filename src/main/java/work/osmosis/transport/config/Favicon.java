package work.osmosis.transport.config;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * The page asks for its tab icon with the release in the address ({@code /favicon.svg?v=v203}), so that address
 * never changes what it holds and the phone may keep it for a year instead of fetching it on every opening. The
 * plain address, with no release, keeps the default: fetched fresh each time.
 */
@Configuration
class Favicon implements WebMvcConfigurer {

    static final String KEEP_A_YEAR = "private, max-age=31536000, immutable";

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new HandlerInterceptor() {
            @Override
            public boolean preHandle(HttpServletRequest req, HttpServletResponse res, Object handler) {
                if (req.getParameter("v") != null) res.setHeader(HttpHeaders.CACHE_CONTROL, KEEP_A_YEAR);
                return true;
            }
        }).addPathPatterns("/favicon.svg");
    }
}
