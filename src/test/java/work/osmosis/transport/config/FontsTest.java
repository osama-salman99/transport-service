package work.osmosis.transport.config;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import eu.osmosis.auth.core.SsoCookie;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

/** The page loads its fonts from here, never from Google, and the font files may be kept for a year. */
@SpringBootTest(properties = {
        "SSO_SIGNING_KEY=" + FontsTest.KEY, "management.server.port=0"
})
@AutoConfigureMockMvc
class FontsTest {

    static final String KEY = "fonts-test-signing-key-0123456789";

    private static final Cookie OWNER = new Cookie(SsoCookie.NAME,
            SsoCookie.mint(KEY, "osmosis", System.currentTimeMillis() / 1000 + 3600));

    @Autowired
    MockMvc mvc;

    @Test
    void thePageAsksNoOneElseForItsFonts() throws Exception {
        mvc.perform(get("/index.html").cookie(OWNER).accept(MediaType.TEXT_HTML)).andExpect(status().isOk())
                .andExpect(content().string(not(containsString("fonts.googleapis.com"))))
                .andExpect(content().string(containsString("/fonts/inter-v20-latin.woff2")));
    }

    @Test
    void theFontsAreKeptForAYear() throws Exception {
        mvc.perform(get("/fonts/inter-v20-latin.woff2").cookie(OWNER))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("immutable")));
    }
}
