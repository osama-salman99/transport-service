package work.osmosis.transport;

import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import work.osmosis.transport.service.TileService;

/** Who may ask for a map tile, which ones there are, and how long the browser keeps them. */
@SpringBootTest(properties = {"management.server.port=0"})
@AutoConfigureMockMvc
class TileApiTest {

    static final FakeAuthServer AUTH = FakeAuthServer.start()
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

    @MockitoBean
    TileService tiles;

    @Test
    void aViewerGetsTheTileAndTheBrowserKeepsIt() throws Exception {
        when(tiles.get(3, 7, 0)).thenReturn(new TileService.Picture(new byte[] {1, 2}, false));
        mvc.perform(get("/api/tiles/3/7/0").cookie(TestCookies.guest("viewer")))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.IMAGE_PNG))
                .andExpect(content().bytes(new byte[] {1, 2}))
                .andExpect(header().string("Cache-Control", "max-age=604800, private"));
        when(tiles.get(3, 7, 0)).thenReturn(new TileService.Picture(new byte[] {1, 2}, true));
        mvc.perform(get("/api/tiles/3/7/0").cookie(TestCookies.guest("viewer")))
                .andExpect(header().string("Cache-Control", "max-age=86400, private"));
    }

    @Test
    void aTileNobodyHasIsAFailureTheBrowserForgets() throws Exception {
        mvc.perform(get("/api/tiles/3/7/0").cookie(TestCookies.guest("viewer")))
                .andExpect(status().isBadGateway())
                .andExpect(header().string("Cache-Control", "no-store"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"20/0/0", "3/8/0", "3/0/8", "3/-1/0", "3/0/1.5", "3/0/x", "3/0/0.png", "100/0/0",
            "3/99999999999/0", "3/0", "3/0/0/0"})
    void aTileThatDoesNotExistIsNotFound(String tile) throws Exception {
        mvc.perform(get("/api/tiles/" + tile).cookie(TestCookies.guest("viewer"))).andExpect(status().isNotFound());
        verify(tiles, never()).get(anyInt(), anyInt(), anyInt());
    }

    @Test
    void withoutThePrivilegeThereIsNoTile() throws Exception {
        mvc.perform(get("/api/tiles/3/7/0").cookie(TestCookies.guest("other")).accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/tiles/3/7/0")).andExpect(status().is3xxRedirection());
        verify(tiles, never()).get(anyInt(), anyInt(), anyInt());
    }
}
