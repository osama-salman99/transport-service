package work.osmosis.transport;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Signed-in people who are not the owner hold what osmosis-auth (faked here) says. Transport has no
 * endpoint that changes anything, so transport:view opens all of it; a lights-only guest gets the
 * "no access" page, never the login.
 */
@SpringBootTest(properties = {"SSO_SIGNING_KEY=" + TestCookies.KEY, "management.server.port=0"})
@AutoConfigureMockMvc
class GuestAccessTest {

    static final FakeAuthServer AUTH = FakeAuthServer.start()
            .grant("alice", "home-control:lights")
            .grant("viewer", "transport:view")
            .grant("other", "transport:other");

    @DynamicPropertySource
    static void lookup(DynamicPropertyRegistry registry) {
        registry.add("osmosis.auth.lookup-url", AUTH::url);
    }

    @AfterAll
    static void stop() {
        AUTH.close();
    }

    @Autowired
    MockMvc mvc;

    @ParameterizedTest
    @ValueSource(strings = {"/", "/index.html", "/api/trips", "/api/recording/stats", "/osmosis/me"})
    void aLightsGuestGetsTheNoAccessPage(String path) throws Exception {
        mvc.perform(get(path).cookie(TestCookies.alice()).accept(MediaType.TEXT_HTML))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist("Location"))
                .andExpect(content().string(containsString("Ask the owner for access.")))
                .andExpect(content().string(containsString("Transport")))
                .andExpect(content().string(containsString("https://auth.example.test/logout?next=")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/trips", "/api/stops", "/api/vehicles", "/osmosis/me"})
    void aLightsGuestGetsNoAccessAsJson(String path) throws Exception {
        mvc.perform(get(path).cookie(TestCookies.alice()).accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist("Location"))
                .andExpect(content().json("{\"error\":\"no access\"}", JsonCompareMode.STRICT));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/", "/index.html", "/api/trips", "/api/stops", "/api/recording/stats"})
    void aViewerReadsEverything(String path) throws Exception {
        mvc.perform(get(path).cookie(TestCookies.guest("viewer"))).andExpect(status().isOk());
    }

    @Test
    void aViewerIsToldOnlyTransportPrivileges() throws Exception {
        mvc.perform(get("/osmosis/me").cookie(TestCookies.guest("viewer")))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"user\":\"viewer\",\"owner\":false,\"privileges\":[\"transport:view\"]}",
                        JsonCompareMode.STRICT));
    }

    @Test
    void anotherTransportPrivilegeOpensThePageButNotTheData() throws Exception {
        mvc.perform(get("/").cookie(TestCookies.guest("other"))).andExpect(status().isOk());
        mvc.perform(get("/api/trips").cookie(TestCookies.guest("other")).accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isForbidden())
                .andExpect(content().json("{\"error\":\"forbidden\"}", JsonCompareMode.STRICT));
    }
}
