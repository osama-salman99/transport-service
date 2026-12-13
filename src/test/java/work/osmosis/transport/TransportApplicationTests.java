package work.osmosis.transport;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(properties = {"management.server.port=0"})
class TransportApplicationTests extends WithSignInService {

    @Test
    void contextLoads() {
    }
}
