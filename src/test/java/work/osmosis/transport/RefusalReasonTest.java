package work.osmosis.transport;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/**
 * A refused change must carry its reason all the way out of the real server, because the settings
 * page shows that reason. MockMvc never renders the error answer, so this one runs on a real port.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "SSO_SIGNING_KEY=" + TestCookies.KEY, "management.server.port=0",
        "osmosis.auth.lookup-url=http://127.0.0.1:9/api/me"})
class RefusalReasonTest {

    @LocalServerPort
    int port;

    @Test
    void aRefusedChangeSaysWhy() throws Exception {
        String sso = "osmosis_sso=" + TestCookies.OWNER_V1;
        HttpClient http = HttpClient.newHttpClient();
        HttpResponse<String> token = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/csrf"))
                .header("Cookie", sso).build(), HttpResponse.BodyHandlers.ofString());
        String session = token.headers().firstValue("Set-Cookie").orElseThrow().split(";")[0];
        Matcher header = Pattern.compile("\"headerName\":\"([^\"]+)\"").matcher(token.body());
        Matcher value = Pattern.compile("\"token\":\"([^\"]+)\"").matcher(token.body());
        assertThat(header.find() && value.find()).isTrue();

        HttpResponse<String> refused = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/settings/trips"))
                .header("Cookie", sso + "; " + session).header(header.group(1), value.group(1))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"name\":\"   \"}")).build(), HttpResponse.BodyHandlers.ofString());

        assertThat(refused.statusCode()).isEqualTo(400);
        assertThat(refused.body()).contains("De rit heeft een naam nodig.");
    }
}
