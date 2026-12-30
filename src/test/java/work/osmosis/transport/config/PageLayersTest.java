package work.osmosis.transport.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Nothing flashes as it moves. For as long as a transform or a fade runs, the browser gives the part a drawing of its own, and
 * whatever lies over it another; on a tablet a drawing made anew is missing for a frame or two. So a part either has its own
 * drawing for good (will-change), or moves by one of the numbers registered in the style sheet, which only paint.
 */
class PageLayersTest {

    /** What may move by transform or opacity: it has a drawing of its own from the moment it is there. */
    private static final List<String> OWN = List.of(".screen", ".screen-inner", "#board-scroll", "#livemap");

    /** Endless ones, which would have the page paint for hours, and the pictures of an iPhone's view transition. */
    private static final Set<String> ALLOWED = Set.of("breathe", "spin", "tx-hold", "tx-out", "tx-in");

    private static final String MOVING = "(?:all|transform|opacity|filter|scale|translate|rotate)";
    private static final Pattern RULE = Pattern.compile("([^{};]+)\\{([^{}]*)\\}");
    private static final Pattern EASED = Pattern.compile("(?:^|[\\s;])transition\\s*:(?:[^;]*,)?\\s*" + MOVING + "\\b");
    private static final Pattern FRAMES = Pattern.compile("@keyframes\\s+([-\\w]+)\\s*\\{((?:[^{}]*\\{[^{}]*\\})*)");

    @ParameterizedTest
    @ValueSource(strings = {"index.html", "settings.html"})
    void onlyWhatHasItsOwnDrawingMovesByTransformOrOpacity(String file) throws IOException {
        String css = css(file);
        Set<String> wrong = new TreeSet<>();
        Set<String> kept = new TreeSet<>();
        for (Matcher m = RULE.matcher(css); m.find(); ) {
            for (String selector : m.group(1).trim().split(",\\s*(?![^(]*\\))")) {
                if (m.group(2).contains("will-change:")) kept.add(selector.trim());
                if (EASED.matcher(m.group(2)).find() && !OWN.contains(selector.trim())) wrong.add(selector.trim());
            }
        }
        assertThat(wrong).as("move these by --show, --shrink or --slide-x").isEmpty();
        if (file.equals("index.html")) assertThat(kept).containsAll(OWN);
    }

    @ParameterizedTest
    @ValueSource(strings = {"index.html", "settings.html"})
    void anAnimationMovesByANumberUnlessItIsEndless(String file) throws IOException {
        Set<String> wrong = new TreeSet<>();
        for (Matcher m = FRAMES.matcher(css(file)); m.find(); ) {
            if (!ALLOWED.contains(m.group(1)) && Pattern.compile("[\\s{;]" + MOVING + "\\s*:").matcher(m.group(2)).find()) wrong.add(m.group(1));
        }
        assertThat(wrong).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"index.html", "settings.html"})
    void everyNumberThatMovesIsRegisteredElseItWouldJump(String file) throws IOException {
        String css = css(file);
        for (String number : List.of("--show", "--shrink", "--slide-x", "--slide-y")) {
            if (css.contains("var(" + number + ")")) {
                assertThat(css).containsPattern("@property " + number + " \\{ syntax: '[^']+'; inherits: false; initial-value: [^;]+; \\}");
            }
        }
        assertThat(css).contains("@property --show {");
    }

    private static String css(String file) throws IOException {
        try (InputStream in = PageLayersTest.class.getResourceAsStream("/static/" + file)) {
            String page = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            StringBuilder css = new StringBuilder();
            for (Matcher m = Pattern.compile("(?s)<style>(.*?)</style>").matcher(page); m.find(); ) css.append(m.group(1));
            return css.toString().replaceAll("(?s)/\\*.*?\\*/", "");
        }
    }
}
