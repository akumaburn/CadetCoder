package com.eonmux.cadetcoder.harness;

import org.junit.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Reading into a plain value by a dotted path, and writing one as the text everything hashes.
 *
 * <p>A path that does not lead anywhere is an answer, not a crash: whoever asked is told which
 * path and whether it was a name or an element that was missing. The canonical text is the one
 * form two equal values always share, so its rules are checked here directly.</p>
 */
public class APlainValueIsReadByPathAndWrittenOneWayTest {

    private static Map<String, Object> object(Object... pairs) {
        Map<String, Object> value = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            value.put((String) pairs[i], pairs[i + 1]);
        }
        return value;
    }

    @Test
    public void aPathWalksThroughObjectsAndListsAlike() {
        Object value = object("grid", List.of(List.of(1, 2), List.of(3, 4)));

        JsonPath.Lookup lookup = JsonPath.lookUp(value, "grid.1.0");

        assertThat(lookup.resolved()).isTrue();
        assertThat(lookup.value()).isEqualTo(3);
    }

    @Test
    public void anEmptyPathIsTheWholeValue() {
        Object value = object("pos", 2);

        JsonPath.Lookup lookup = JsonPath.lookUp(value, "");

        assertThat(lookup.resolved()).isTrue();
        assertThat(lookup.value()).isSameAs(value);
    }

    @Test
    public void aNameThatIsNotThereSaysWhichPathFailed() {
        Object value = object("hud", object("score", 4));

        JsonPath.Lookup lookup = JsonPath.lookUp(value, "hud.lives");

        assertThat(lookup.resolved()).isFalse();
        assertThat(lookup.failure()).isEqualTo("no such path: hud.lives");
    }

    @Test
    public void anElementPastTheEndOfAListIsMissingRatherThanUnnamed() {
        Object value = object("items", List.of("a"));

        JsonPath.Lookup lookup = JsonPath.lookUp(value, "items.3");

        assertThat(lookup.failure()).isEqualTo("no such element: items.3");
    }

    @Test
    public void aListIsNotReadByName() {
        Object value = object("items", List.of("a"));

        JsonPath.Lookup lookup = JsonPath.lookUp(value, "items.first");

        assertThat(lookup.failure()).isEqualTo("no such path: items.first");
    }

    @Test
    public void aValueIsHeldAsFoundEvenWhenItIsNull() {
        Map<String, Object> value = object("door", null);

        JsonPath.Lookup lookup = JsonPath.lookUp(value, "door");

        assertThat(lookup.resolved()).isTrue();
        assertThat(lookup.value()).isNull();
    }

    @Test
    public void keysAreWrittenInOrderWhateverOrderTheyWereMadeIn() {
        Object value = object("b", 1, "a", object("d", true, "c", null));

        String text = CanonicalJson.of(value);

        assertThat(text).isEqualTo("{\"a\":{\"c\":null,\"d\":true},\"b\":1}");
    }

    @Test
    public void aWholeNumberIsWrittenWithoutAFraction() {
        List<Object> value = List.of(3.0, 1.5, -2.0, 7L);

        String text = CanonicalJson.of(value);

        assertThat(text).isEqualTo("[3,1.5,-2,7]");
    }

    @Test
    public void aNumberJsonCannotSayIsWrittenAsTextRatherThanBreakingTheWriter() {
        List<Object> value = List.of(Double.NaN, Double.POSITIVE_INFINITY);

        String text = CanonicalJson.of(value);

        assertThat(text).isEqualTo("[\"NaN\",\"Infinity\"]");
    }

    @Test
    public void controlCharactersAreEscaped() {
        String value = "a\"b\\c\nd\te\u0001";

        String text = CanonicalJson.of(value);

        assertThat(text).isEqualTo("\"a\\\"b\\\\c\\nd\\te\\u0001\"");
    }

    @Test
    public void somethingThatIsNotAValueIsNamedRatherThanSerialised() {
        List<Object> value = new ArrayList<>();
        value.add(new StringBuilder("raw"));

        String text = CanonicalJson.of(value);

        assertThat(text).isEqualTo("[\"StringBuilder:raw\"]");
    }
}
