package work.osmosis.transport.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.web.server.ResponseStatusException;

/** The owner's hand-drawn map is kept in the database, refused when it isn't one, and can be removed. */
@SpringBootTest(properties = {"SSO_SIGNING_KEY=map-test-signing-key-0123456789", "management.server.port=0",
        "osmosis.auth.lookup-url=http://127.0.0.1:9/api/me"})
@DirtiesContext
class MapDrawingStoreTest {

    @Autowired
    MapDrawingStore store;

    @Test
    void aDrawingIsKeptRefusedOrRemoved() {
        assertThat(store.get()).isNull();
        store.save("{\"stations\":[{\"code\":\"NL:S:9001\",\"x\":1,\"y\":2}],\"routes\":[]}");
        assertThat(store.get()).contains("NL:S:9001");
        store.save("{\"stations\":[],\"routes\":[{\"line\":\"5\"}]}");
        assertThat(store.get()).contains("\"5\"").doesNotContain("NL:S:9001");

        assertThatThrownBy(() -> store.save("not json")).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> store.save("{\"stations\":[]}")).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> store.save("[1,2]")).isInstanceOf(ResponseStatusException.class);
        assertThat(store.get()).contains("\"5\"");

        store.clear();
        assertThat(store.get()).isNull();
    }
}
