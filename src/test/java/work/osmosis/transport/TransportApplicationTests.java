package work.osmosis.transport;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(properties = {"SSO_SIGNING_KEY=test-signing-key", "management.server.port=0"})
class TransportApplicationTests {

    @Test
    void contextLoads() {
    }
}
