package work.osmosis.transport.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import work.osmosis.transport.model.Stop;

/**
 * The lines on the home screen's map are worked out from what runs: a journey on a boarding stop's
 * panel that takes you where the trip goes makes its line one of the trip's lines. Made-up stops on
 * a made-up line; drgl is faked.
 */
@SpringBootTest(properties = {"SSO_SIGNING_KEY=line-test-signing-key-0123456789", "management.server.port=0",
        "osmosis.auth.lookup-url=http://127.0.0.1:9/api/me"})
@DirtiesContext
class LineServiceTest {

    @MockitoBean
    OvapiService ovapi;
    @MockitoBean
    JourneyRouteService routes;
    @MockitoBean
    JourneyShapeService shapes;

    @Autowired
    TripStore store;
    @Autowired
    LineService lines;

    @Test
    void aLineIsLearnedFromTheJourneysThatTakeYouThere() {
        store.saveStop("NL:S:1", new TripStore.StopInput("Dorp", 50.000, 5.000));
        store.saveStop("NL:S:2", new TripStore.StopInput("Markt", 50.005, 5.010));
        store.saveStop("NL:S:3", new TripStore.StopInput("Station", 50.020, 5.020));
        store.addTrip(new TripStore.TripInput("Naar het station", null, false, List.of("NL:S:1"), List.of("NL:S:3")));

        // Line 5 runs on past the station; line 6 goes the other way and is no use for this trip.
        when(ovapi.journeysAt("NL:S:1")).thenReturn(List.of(
                new OvapiService.JourneyAt("OP:5:100", "20300101", "5", "TRAM"),
                new OvapiService.JourneyAt("OP:6:200", "20300101", "6", "BUS")));
        when(routes.stopSequence("OP:5:100", "20300101")).thenReturn(List.of("NL:S:1", "NL:S:2", "NL:S:3", "NL:S:99"));
        when(routes.stopSequence("OP:6:200", "20300101")).thenReturn(List.of("NL:S:3", "NL:S:1"));
        when(shapes.valid(anyString(), anyString())).thenReturn(true);
        when(shapes.shape("OP:5:100", "20300101")).thenReturn(List.of(
                new double[]{50.000, 5.000}, new double[]{50.005, 5.010}, new double[]{50.020, 5.020}, new double[]{50.040, 5.030}));

        lines.learn();

        assertThat(lines.lines()).singleElement().satisfies(l -> {
            assertThat(l.key()).isEqualTo("OP:5");
            assertThat(l.line()).isEqualTo("5");
            assertThat(l.mode()).isEqualTo("TRAM");
            assertThat(l.trip()).isEqualTo("naar-het-station");
            assertThat(l.stops()).containsExactly("NL:S:1", "NL:S:2", "NL:S:3");
            assertThat(l.head()).isNull();   // it starts at the first stop
            assertThat(l.tail()).containsExactly(50.040, 5.030);   // and carries on north
        });
        assertThat(lines.tripIdPrefixes()).containsExactly("OP:5:");

        // Once the trip is gone, its line is no longer drawn.
        store.deleteTrip("naar-het-station");
        assertThat(lines.lines()).isEmpty();
    }

    @Test
    void aJourneyIdNamesItsOperatorAndLine() {
        assertThat(LineService.keyOf("OP:5:1001")).isEqualTo("OP:5");
        assertThat(LineService.keyOf("nonsense")).isNull();
        assertThat(LineService.keyOf(null)).isNull();
    }

    @Test
    void theDirectionPastAStopIsReadAlongTheShape() {
        Stop stop = new Stop("NL:S:1", "Dorp", 50.0, 5.0);
        List<double[]> shape = List.of(new double[]{49.990, 5.0}, new double[]{49.996, 5.0}, new double[]{50.0, 5.0},
                new double[]{50.002, 5.0}, new double[]{50.010, 5.0});
        // About 500 m on, or the shape's end when it is shorter than that.
        assertThat(LineService.lead(shape, stop, 1)).containsExactly(50.010, 5.0);
        assertThat(LineService.lead(shape, stop, -1)).containsExactly(49.990, 5.0);
        // A shape that ends at the stop has nowhere further to point.
        assertThat(LineService.lead(List.of(new double[]{49.99, 5.0}, new double[]{50.0, 5.0}), stop, 1)).isNull();
    }
}
