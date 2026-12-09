package com.eonmux.cadetcoder.harness.tools;

import com.eonmux.cadetcoder.harness.belief.BeliefStoreException;
import com.eonmux.cadetcoder.harness.ledger.LedgerException;
import com.eonmux.cadetcoder.harness.model.ModelException;
import com.eonmux.cadetcoder.harness.model.ModelStoreException;
import com.eonmux.cadetcoder.harness.model.lang.ModelRuntimeException;
import com.eonmux.cadetcoder.harness.model.lang.ModelSyntaxException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;

/**
 * The one way a deliberation reaches anything: a tool name, some arguments, and a string back.
 *
 * <h2>Why a mistake comes back as an answer and not as a failure</h2>
 *
 * <p>Every call here was written by a language model, so a mistyped argument, a version that does
 * not exist and a goal the model never defined are all ordinary events rather than exceptional
 * ones. Thrown, each of them ends a run that had everything it needed to recover; answered, each
 * costs one turn and tells the agent exactly what to write instead. What is deliberately not
 * caught is a spent budget -- the run is over and pretending otherwise would let it keep spending
 * -- and anything nobody anticipated, which is a defect in the harness and should be loud.</p>
 *
 * <h2>Why every call is written down</h2>
 *
 * <p>The transcript the agent sees is compacted as a run grows, so it is not a record of what the
 * run did. The log is: it survives compaction, it says what was refused as well as what ran, and it
 * is what a report at the end of a run is written from.</p>
 */
public final class Toolbox {

    /** What an answer starts with when the call was refused rather than run. */
    public static final String REFUSED = "refused: ";

    /** What runs each tool the catalog offers. */
    private static final Map<String, BiFunction<ToolSession, ToolArgs, String>> TOOLS =
            Map.ofEntries(
                    Map.entry(ToolName.OBSERVE, (session, args) -> LedgerTools.observe(session)),
                    Map.entry(ToolName.LEDGER_TAIL, LedgerTools::tail),
                    Map.entry(ToolName.LEDGER_GET, LedgerTools::get),
                    Map.entry(ToolName.WRITE_MODEL, ModelTools::write),
                    Map.entry(ToolName.CERTIFY, ModelTools::certify),
                    Map.entry(ToolName.COVERAGE, ModelTools::coverage),
                    Map.entry(ToolName.PLAN, PlanTools::plan),
                    Map.entry(ToolName.SIMULATE, PlanTools::simulate),
                    Map.entry(ToolName.DISCRIMINATE, PlanTools::discriminate),
                    Map.entry(ToolName.FIT_PREDICATE, PlanTools::fit),
                    Map.entry(ToolName.COMMIT, ActTools::commit),
                    Map.entry(ToolName.RESET, ActTools::reset),
                    Map.entry(ToolName.BELIEF_ADD, BeliefTools::add),
                    Map.entry(ToolName.BELIEF_REFUTE, BeliefTools::refute),
                    Map.entry(ToolName.BELIEF_QUESTION, BeliefTools::question),
                    Map.entry(ToolName.BELIEF_RESOLVE, BeliefTools::resolve),
                    Map.entry(ToolName.BELIEFS, (session, args) -> BeliefTools.all(session)),
                    Map.entry(ToolName.NOTES_APPEND, NoteTools::append),
                    Map.entry(ToolName.NOTES_READ, NoteTools::read),
                    Map.entry(ToolName.MODELS, ModelTools::list),
                    Map.entry(ToolName.MODEL_SOURCE, ModelTools::source),
                    Map.entry(ToolName.BUDGET, (session, args) -> StatusBlock.budget(session)));

    private final ToolSession    session;
    private final List<ToolCall> log = new ArrayList<>();

    /**
     * Builds a toolbox over one run.
     *
     * @param session the run
     */
    public Toolbox(ToolSession session) {
        if (session == null) {
            throw new IllegalArgumentException("a toolbox needs a run to work on");
        }
        this.session = session;
    }

    /** The run this toolbox works on. */
    public ToolSession session() {
        return session;
    }

    /** Every call this run has made, oldest first. */
    public List<ToolCall> log() {
        return Collections.unmodifiableList(new ArrayList<>(log));
    }

    /** The most recent call, or {@code null} when nothing has been called yet. */
    public ToolCall last() {
        return log.isEmpty() ? null : log.get(log.size() - 1);
    }

    /**
     * Where the world is, with everything standing about the run underneath it.
     *
     * <h2>Why the driver does not call {@code observe} for this</h2>
     *
     * <p>The driver has to put this in front of the agent twice over: once to start a run, and
     * again whenever it compacts the transcript out from under it. Neither is something the agent
     * asked for, so charging it a tool call would make the tally say the agent spent turns it never
     * spent, and would fill its own log with calls it did not make. This is the same text the
     * {@code observe} tool answers with; what differs is who is speaking.</p>
     *
     * @return the block the agent reads
     */
    public String observation() {
        return LedgerTools.observe(session);
    }

    /**
     * Where the run stands, without what can be seen.
     *
     * @return the standing facts, one to a line
     */
    public String status() {
        return StatusBlock.render(session);
    }

    /**
     * Runs one tool call.
     *
     * @param tool      what the agent asked for
     * @param arguments what it asked with
     * @return what to tell it, which may be a refusal
     * @throws com.eonmux.cadetcoder.harness.budget.BudgetExceededException if the run is over
     */
    public String dispatch(String tool, Map<String, Object> arguments) {
        session.budget().countToolCall();
        ToolSchema schema = ToolCatalog.of(tool);
        if (schema == null) {
            return refuse(tool, arguments, "there is no tool called " + tool + "; there is "
                                           + String.join(", ", ToolCatalog.names()));
        }
        try {
            return answer(tool, arguments, run(schema.name(), new ToolArgs(schema, arguments)));
        } catch (IllegalArgumentException | ModelException | ModelSyntaxException
                 | ModelRuntimeException | ModelStoreException | LedgerException
                 | BeliefStoreException | ToolException mistaken) {
            return refuse(tool, arguments, mistaken.getMessage());
        }
    }

    private String run(String tool, ToolArgs args) {
        BiFunction<ToolSession, ToolArgs, String> running = TOOLS.get(tool);
        if (running == null) {
            throw new IllegalStateException("the catalog offers " + tool
                                            + " and nothing here runs it");
        }
        return running.apply(session, args);
    }

    private String refuse(String tool, Map<String, Object> arguments, String reason) {
        String said = REFUSED + reason;
        log.add(new ToolCall(tool, arguments, said, true));
        return said;
    }

    private String answer(String tool, Map<String, Object> arguments, String said) {
        log.add(new ToolCall(tool, arguments, said, false));
        return said;
    }
}
