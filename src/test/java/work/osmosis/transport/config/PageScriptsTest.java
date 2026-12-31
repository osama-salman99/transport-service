package work.osmosis.transport.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import eu.osmosis.auth.core.SsoCookie;
import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import work.osmosis.transport.WithSignInService;

/** The page may run its own scripts, show pictures from this site, and nothing else. */
@SpringBootTest(properties = {
        "management.server.port=0"
})
@AutoConfigureMockMvc
class PageScriptsTest extends WithSignInService {

    /** A comment, or a script with what stands in it. */
    private static final Pattern SCRIPT = Pattern.compile("<!--.*?-->|<script\\b([^>]*)>(.*?)</script>", Pattern.DOTALL);

    private static final Cookie OWNER = new Cookie(SsoCookie.NAME,
            SsoCookie.mint(KEY, "owner", System.currentTimeMillis() / 1000 + 3600));

    @Autowired
    MockMvc mvc;

    @Test
    void everyScriptInThePageMayRun() throws Exception {
        MockHttpServletResponse page = mvc.perform(get("/index.html").cookie(OWNER).accept(MediaType.TEXT_HTML))
                .andExpect(status().isOk()).andReturn().getResponse();
        String rule = page.getHeader("Content-Security-Policy");
        int scripts = 0;
        for (Matcher m = SCRIPT.matcher(page.getContentAsString(StandardCharsets.UTF_8)); m.find(); ) {
            if (m.group(2) == null || m.group(2).isEmpty() || m.group(1).contains("src=")) continue;
            byte[] print = MessageDigest.getInstance("SHA-256").digest(m.group(2).getBytes(StandardCharsets.UTF_8));
            assertThat(rule).as(m.group(2)).contains("'sha256-" + Base64.getEncoder().encodeToString(print) + "'");
            scripts++;
        }
        assertThat(scripts).isPositive();
        assertThat(rule).contains("; worker-src 'self' blob:;");
        // The street pictures come from here too: no other site learns who looks at the map, when and where.
        assertThat(rule).doesNotContain("openstreetmap");
        assertThat(page.getContentAsString(StandardCharsets.UTF_8)).doesNotContain("tile.openstreetmap.org")
                .contains("'/api/tiles/{z}/{x}/{y}'").contains("https://www.openstreetmap.org/copyright");
        // The map's library comes from here, and is kept for a year.
        assertThat(page.getContentAsString(StandardCharsets.UTF_8)).doesNotContain("unpkg.com").contains("'/leaflet-1.9.4/leaflet.js'");
        for (String file : new String[] {"leaflet.js", "leaflet.css", "images/layers.png"}) {
            MockHttpServletResponse r = mvc.perform(get("/leaflet-1.9.4/" + file).cookie(OWNER)).andExpect(status().isOk()).andReturn().getResponse();
            assertThat(r.getHeader("Cache-Control")).contains("immutable");
        }
    }
}
