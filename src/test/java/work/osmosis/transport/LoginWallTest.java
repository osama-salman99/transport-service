package work.osmosis.transport;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.hamcrest.Matchers.startsWith;

import eu.osmosis.auth.core.SsoCookie;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

/** The board, the trips, the settings and the live map are behind the login. */
@SpringBootTest(properties = {"SSO_SIGNING_KEY=" + TestCookies.KEY, "management.server.port=0",
        "osmosis.auth.lookup-url=http://127.0.0.1:9/api/me"})
@AutoConfigureMockMvc
class LoginWallTest {

    @Autowired
    MockMvc mvc;

    @ParameterizedTest
    @ValueSource(strings = {"/", "/index.html", "/api/trips", "/api/stops", "/api/board?trip=x", "/api/vehicles",
            "/api/journey/shape", "/api/recording/stats", "/api/lines", "/api/csrf", "/settings.html", "/osmosis/me"})
    void everyPageNeedsTheLogin(String path) throws Exception {
        mvc.perform(get(path)).andExpect(status().is3xxRedirection())
                .andExpect(header().string("Location", startsWith("https://auth.example.test/")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/trips", "/api/recording/stats"})
    void aForgedCookieIsRefused(String path) throws Exception {
        Cookie forged = new Cookie(SsoCookie.NAME, SsoCookie.mint("not-the-key", "owner", System.currentTimeMillis() / 1000 + 3600));
        mvc.perform(get(path).cookie(forged)).andExpect(status().is3xxRedirection());
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/trips", "/api/recording/stats"})
    void theLoginLetsYouIn(String path) throws Exception {
        Cookie signedIn = new Cookie(SsoCookie.NAME, SsoCookie.mint(TestCookies.KEY, "owner", System.currentTimeMillis() / 1000 + 3600));
        mvc.perform(get(path).cookie(signedIn)).andExpect(status().isOk());
    }

    @ParameterizedTest
    @ValueSource(strings = {"/manifest.json", "/icon-192.png", "/icon-512.png", "/icon-maskable-512.png",
            "/startup-dark.png", "/favicon.svg", "/favicon.png", "/apple-touch-icon.png",
            "/brand.css", "/version"})
    void theHomeScreenIconAndVersionStayPublic(String path) throws Exception {
        mvc.perform(get(path)).andExpect(status().isOk());
    }
}
