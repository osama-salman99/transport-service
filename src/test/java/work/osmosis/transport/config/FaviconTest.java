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

/** The tab icon is asked for at an address that names the release, and that address may be kept for a year. */
@SpringBootTest(properties = {
        "SSO_SIGNING_KEY=favicon-test-signing-key-0123456789", "management.server.port=0"
})
@AutoConfigureMockMvc
class FaviconTest {

    @Autowired
    MockMvc mvc;

    @Test
    void thePageAsksForTheIconWithItsRelease() throws Exception {
        mvc.perform(get("/index.html").cookie(new Cookie(SsoCookie.NAME, SsoCookie.mint("favicon-test-signing-key-0123456789", "osmosis",
                        System.currentTimeMillis() / 1000 + 3600)))
                        .accept(MediaType.TEXT_HTML))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("href=\"/favicon.svg?v=")));
    }

    @Test
    void theIconWithAReleaseIsKeptForAYearByThisPhoneOnly() throws Exception {
        mvc.perform(get("/favicon.svg").param("v", "v1"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", Favicon.KEEP_A_YEAR));
    }

    @Test
    void thePlainIconAddressIsStillFetchedFresh() throws Exception {
        mvc.perform(get("/favicon.svg"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", not(containsString("immutable"))));
    }
}
