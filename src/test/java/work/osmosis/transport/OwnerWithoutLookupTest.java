package work.osmosis.transport;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

/**
 * The owner's cookie (the contract's v1 vector) opens everything with osmosis-auth unreachable: the
 * lookup URL points at a port nothing answers on. A guest, who does need the lookup, then holds nothing.
 */
@SpringBootTest(properties = {"SSO_SIGNING_KEY=" + TestCookies.KEY, "management.server.port=0",
        "osmosis.auth.lookup-url=http://127.0.0.1:9/api/me"})
@AutoConfigureMockMvc
class OwnerWithoutLookupTest {

    @Autowired
    MockMvc mvc;

    @ParameterizedTest
    @ValueSource(strings = {"/", "/index.html", "/api/trips", "/api/stops", "/api/recording/stats"})
    void theOwnerGetsInWithTheLookupDown(String path) throws Exception {
        mvc.perform(get(path).cookie(TestCookies.owner())).andExpect(status().isOk());
    }

    @Test
    void theOwnerHoldsEverything() throws Exception {
        mvc.perform(get("/osmosis/me").cookie(TestCookies.owner()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.owner").value(true))
                .andExpect(jsonPath("$.privileges[0]").value("*"));
    }

    @Test
    void aGuestHoldsNothingWhileTheLookupIsDown() throws Exception {
        mvc.perform(get("/api/trips").cookie(TestCookies.guest("viewer-while-down")).accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist("Location"))
                .andExpect(content().string(containsString("no access")));
    }
}
