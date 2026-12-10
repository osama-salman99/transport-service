package work.osmosis.transport;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * A new install starts with no stops and no trips, and the owner adds them on the settings page.
 * Every test gets a fresh, empty database.
 */
@SpringBootTest(properties = {"SSO_SIGNING_KEY=" + TestCookies.KEY, "management.server.port=0",
        "osmosis.auth.lookup-url=http://127.0.0.1:9/api/me"})
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class SettingsApiTest {

    @Autowired
    MockMvc mvc;

    private MockHttpServletRequestBuilder owner(MockHttpServletRequestBuilder r) {
        return r.cookie(TestCookies.owner()).with(csrf()).contentType(MediaType.APPLICATION_JSON);
    }

    private void stop(String code, String name, double lat, double lon) throws Exception {
        mvc.perform(owner(put("/api/settings/stops/" + code))
                        .content("{\"name\":\"" + name + "\",\"lat\":" + lat + ",\"lon\":" + lon + "}"))
                .andExpect(status().isOk());
    }

    @Test
    void aNewInstallHasNoStopsTripsOrLines() throws Exception {
        for (String path : new String[]{"/api/stops", "/api/trips", "/api/lines"}) {
            mvc.perform(get(path).cookie(TestCookies.owner())).andExpect(status().isOk()).andExpect(content().json("[]"));
        }
    }

    @Test
    void theRecorderIsOffUnlessSwitchedOn() throws Exception {
        mvc.perform(get("/api/recording/stats").cookie(TestCookies.owner()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.enabled").value(false));
    }

    @Test
    void theOwnerAddsStopsAndATripWithItsWayBack() throws Exception {
        stop("NL:S:9001", "Dorpsplein", 50.1, 5.1);
        stop("NL:S:9002", "Station", 50.2, 5.2);
        mvc.perform(get("/api/stops").cookie(TestCookies.owner()))
                .andExpect(jsonPath("$[0].code").value("NL:S:9001"))
                .andExpect(jsonPath("$[1].name").value("Station"))
                .andExpect(jsonPath("$[1].lat").value(50.2));

        mvc.perform(owner(post("/api/settings/trips"))
                        .content("{\"name\":\"Naar het Station\",\"from\":[\"NL:S:9001\"],\"to\":[\"NL:S:9002\"]}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").value("naar-het-station"));
        mvc.perform(owner(post("/api/settings/trips"))
                        .content("{\"name\":\"Naar huis\",\"pair\":\"naar-het-station\",\"showAlight\":true,"
                                + "\"from\":[\"NL:S:9002\"],\"to\":[\"NL:S:9001\"]}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.pair").value("naar-het-station"));

        // A pair goes both ways; the trips keep the order they were added in.
        mvc.perform(get("/api/trips").cookie(TestCookies.owner()))
                .andExpect(jsonPath("$[0].id").value("naar-het-station"))
                .andExpect(jsonPath("$[0].pair").value("naar-huis"))
                .andExpect(jsonPath("$[1].showAlight").value(true))
                .andExpect(jsonPath("$[1].from[0]").value("NL:S:9002"));

        mvc.perform(owner(post("/api/settings/trips/naar-huis/move").param("by", "-1"))).andExpect(status().isNoContent());
        mvc.perform(get("/api/trips").cookie(TestCookies.owner())).andExpect(jsonPath("$[0].id").value("naar-huis"));

        // A stop a trip still uses stays, and says why.
        mvc.perform(owner(delete("/api/settings/stops/NL:S:9002")))
                .andExpect(status().isConflict())
                .andExpect(status().reason(containsString("Naar")));

        // Without the trip back, the other trip has no pair any more.
        mvc.perform(owner(delete("/api/settings/trips/naar-huis"))).andExpect(status().isNoContent());
        mvc.perform(get("/api/trips").cookie(TestCookies.owner()))
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].pair").doesNotExist());
    }

    @Test
    void aChangeThatMakesNoSenseIsRefusedWithItsReason() throws Exception {
        mvc.perform(owner(put("/api/settings/stops/not a code")).content("{\"name\":\"X\",\"lat\":1,\"lon\":1}"))
                .andExpect(status().isBadRequest());
        mvc.perform(owner(put("/api/settings/stops/NL:S:1")).content("{\"name\":\"X\",\"lat\":91,\"lon\":1}"))
                .andExpect(status().isBadRequest()).andExpect(status().reason(containsString("breedte")));
        mvc.perform(owner(post("/api/settings/trips")).content("{\"name\":\"Ergens\",\"from\":[\"NL:S:404\"],\"to\":[\"NL:S:404\"]}"))
                .andExpect(status().isBadRequest()).andExpect(status().reason(containsString("NL:S:404")));
        mvc.perform(get("/api/trips").cookie(TestCookies.owner())).andExpect(content().json("[]"));
    }

    @Test
    void aChangeNeedsThePagesToken() throws Exception {
        mvc.perform(put("/api/settings/stops/NL:S:1").cookie(TestCookies.owner()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"X\",\"lat\":1,\"lon\":1}"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/csrf").cookie(TestCookies.owner()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.token").isNotEmpty());
    }
}
