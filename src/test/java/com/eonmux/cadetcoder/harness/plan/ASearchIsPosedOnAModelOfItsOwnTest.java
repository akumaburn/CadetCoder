package com.eonmux.cadetcoder.harness.plan;

import com.eonmux.cadetcoder.harness.model.WorldModel;
import com.eonmux.cadetcoder.harness.model.lang.LanguageGuide;
import org.junit.Test;

import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What a search is asked, and the model it is asked of.
 *
 * <p>A search runs the model thousands of times, so it runs a fresh copy: the caller's model keeps
 * the coverage it had, and a goal the caller left to the model is the fresh model's own.</p>
 */
public class ASearchIsPosedOnAModelOfItsOwnTest {

    private static final Object START = Map.of("pos", 0, "carried", 0);

    @Test
    public void aSearchRunsOnAFreshCopyOfTheModel() {
        WorldModel    model   = WorldModel.load(LanguageGuide.EXAMPLE);
        SearchProblem problem = new SearchProblem(model, START, null, null);

        SearchProblem posed = problem.onFreshModel();

        assertThat(posed.model()).isNotSameAs(model);
        assertThat(posed.model().digest()).isEqualTo(model.digest());
        assertThat(posed.start()).isSameAs(START);
        assertThat(model.coverage().covered()).isZero();
    }

    @Test
    public void aGoalLeftToTheModelIsTheModelsOwn() {
        WorldModel    model = WorldModel.load(LanguageGuide.EXAMPLE);
        SearchProblem posed = new SearchProblem(model, START, null, null).onFreshModel();

        Predicate<Object> goal = posed.goal();

        assertThat(goal.test(Map.of("pos", 3, "carried", 0))).isTrue();
        assertThat(goal.test(START)).isFalse();
    }

    @Test
    public void aGoalTheCallerGaveIsKept() {
        Predicate<Object> given = state -> true;
        List<Object>      moves = List.of(Map.of("move", 1));

        SearchProblem posed = new SearchProblem(WorldModel.load(LanguageGuide.EXAMPLE), START, moves,
                                                given).onFreshModel();

        assertThat(posed.goal()).isSameAs(given);
        assertThat(posed.offered()).isSameAs(moves);
    }
}
