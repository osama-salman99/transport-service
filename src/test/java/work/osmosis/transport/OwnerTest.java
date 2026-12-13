package work.osmosis.transport;

import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

/**
 * The owner's cookie (the contract's v1 vector), once osmosis-auth says it is the owner's, opens
 * everything and holds every privilege. A guest osmosis-auth does not know goes to the login.
 */
@SpringBootTest(properties = {"management.server.port=0"})
@AutoConfigureMockMvc
class OwnerTest extends WithSignInService {

    @Autowired
    MockMvc mvc;

    @ParameterizedTest
    @ValueSource(strings = {"/", "/index.html", "/api/trips", "/api/stops", "/api/recording/stats"})
    void theOwnerGetsIn(String path) throws Exception {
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
    void aGuestOsmosisAuthDoesNotKnowGoesToTheLogin() throws Exception {
        mvc.perform(get("/api/trips").cookie(TestCookies.guest("stranger")))
                .andExpect(status().is3xxRedirection())
                .andExpect(header().string("Location", startsWith("https://auth.example.test/")));
    }
}
