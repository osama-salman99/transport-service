package work.osmosis.transport.controller;

import eu.osmosis.auth.core.RequiresPrivilege;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import work.osmosis.transport.service.TileService;

import java.time.Duration;

/** The street map's pictures, so the browser never asks OpenStreetMap itself. */
@RestController
@RequiresPrivilege("transport:view")
public class TileController {

    private final TileService tiles;

    public TileController(TileService tiles) {
        this.tiles = tiles;
    }

    /** One tile. Anything but whole numbers matches no route, and a tile that does not exist is a 404 too. */
    @GetMapping("/api/tiles/{z:\\d{1,2}}/{x:\\d{1,6}}/{y:\\d{1,6}}")
    public ResponseEntity<byte[]> tile(@PathVariable int z, @PathVariable int x, @PathVariable int y) {
        if (!TileService.exists(z, x, y)) return ResponseEntity.notFound().build();
        TileService.Picture picture = tiles.get(z, x, y);
        if (picture == null) {
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY).cacheControl(CacheControl.noStore()).build();
        }
        // An old picture is kept for a day only: a newer one is on its way.
        return ResponseEntity.ok()
                .contentType(MediaType.IMAGE_PNG)
                .cacheControl(CacheControl.maxAge(Duration.ofDays(picture.old() ? 1 : 7)).cachePrivate())
                .body(picture.png());
    }
}
