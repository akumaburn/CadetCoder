package com.eonmux.cadetcoder.harness.model;

import com.eonmux.cadetcoder.harness.model.lang.ExecutionLimits;
import com.eonmux.cadetcoder.harness.model.lang.Interpreter;
import com.eonmux.cadetcoder.harness.model.lang.ModelRuntimeException;
import com.eonmux.cadetcoder.harness.model.lang.Program;
import org.junit.Test;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Asking a model's functions, and carrying across what no observation shows.
 *
 * <p>A function that fails is a model that failed, named by the function. When the question was
 * what an observation means, the failure is a grounding failure, so the rest of the harness can
 * tell a model that cannot read the world from one that reads it and is wrong.</p>
 */
public class AModelIsAskedAndRemembersWhatItCannotSeeTest {

    private static final String SOURCE = """
            fn parse(obs) { return {"pos": obs.pos}; }
            fn step(state, action) { return state; }
            fn predict(state) { return state; }
            fn is_goal(state) { return false; }
            fn twice(n) { return n * 2; }
            fn broken(n) { return n.missing; }
            """;

    private static ModelCalls calls() {
        return new ModelCalls(new Interpreter(Program.parse(SOURCE), ExecutionLimits.standard()));
    }

    private static Map<String, Object> object(Object... pairs) {
        Map<String, Object> value = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            value.put((String) pairs[i], pairs[i + 1]);
        }
        return value;
    }

    @Test
    public void aFunctionIsAskedWithWhatItIsHanded() {
        ModelCalls calls = calls();

        Object answer = calls.invoke("twice", 21.0);

        assertThat(answer).isEqualTo(42.0);
        assertThat(calls.coverage().uncovered()).isNotEmpty();
    }

    @Test
    public void aFunctionThatFailsIsAModelThatFailedNamedByTheFunction() {
        ModelCalls calls = calls();

        assertThatThrownBy(() -> calls.invoke("broken", object("n", 1)))
                .isInstanceOf(ModelException.class)
                .isNotInstanceOf(GroundingException.class)
                .hasMessageStartingWith("broken failed: ")
                .hasCauseInstanceOf(ModelRuntimeException.class);
    }

    @Test
    public void aFailureToSayWhatAnObservationMeansIsAGroundingFailure() {
        ModelCalls calls = calls();

        assertThatThrownBy(() -> calls.ground("broken", object("n", 1)))
                .isInstanceOf(GroundingException.class)
                .hasMessageStartingWith("broken failed: ")
                .hasCauseInstanceOf(ModelException.class);
    }

    @Test
    public void nothingIsQuotedBackAsNothing() {
        assertThat(ModelCalls.describe(null)).isEqualTo("nothing");
        assertThat(ModelCalls.describe(object("b", 1, "a", 2))).isEqualTo("{\"a\":2,\"b\":1}");
    }

    @Test
    public void aHiddenFieldIsCarriedAcrossFromTheStateBefore() {
        HiddenFields hidden = new HiddenFields(Set.of("carrying"));

        Object carried = hidden.carriedInto(object("pos", 2, "carrying", false),
                                            object("pos", 1, "carrying", true));

        assertThat(carried).isEqualTo(object("pos", 2, "carrying", true));
    }

    @Test
    public void withNothingRememberedTheFreshStateStandsAsItIs() {
        HiddenFields        hidden = new HiddenFields(Set.of("carrying"));
        Map<String, Object> fresh  = object("pos", 2);

        Object carried = hidden.carriedInto(fresh, null);

        assertThat(carried).isSameAs(fresh);
    }

    @Test
    public void aHiddenFieldIsLeftOutOfWhatMakesTwoStatesTheSamePlace() {
        HiddenFields hidden = new HiddenFields(Set.of("carrying"));

        String key = hidden.observableKey(object("pos", 2, "carrying", true));

        assertThat(key).isEqualTo("{\"pos\":2}");
    }

    @Test
    public void withNoHiddenFieldsTheWholeStateIsItsKey() {
        HiddenFields hidden = new HiddenFields(Set.of());

        String key = hidden.observableKey(object("pos", 2, "carrying", true));

        assertThat(key).isEqualTo("{\"carrying\":true,\"pos\":2}");
    }
}
