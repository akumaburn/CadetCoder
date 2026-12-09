package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.session.ResumePoint;

import java.util.List;
import java.util.Map;

/**
 * The interrupted agent run a run carries on, if any, and what it is told about it.
 *
 * <p>Immutable, so thread-safe.</p>
 *
 * @param note  what the run is told about the interrupted run it carries on, or empty for a new run
 * @param point the interrupted run it carries on, or {@code null} for a new run
 */
record AgentResumption(String note, ResumePoint.Agent point) {

    /** A new run, which carries nothing on. */
    static final AgentResumption NONE = new AgentResumption("", null);

    AgentResumption {
        note = note == null ? "" : note;
    }

    /**
     * Carries on an interrupted run.
     *
     * @param agent    what the interrupted run left
     * @param briefing what else the run is told about the interrupt, or empty
     * @return the resumption; see {@link AgentResumeNote#of}
     */
    static AgentResumption of(ResumePoint.Agent agent, String briefing) {
        return new AgentResumption(AgentResumeNote.of(agent, briefing), agent);
    }

    /** @return whether this run carries on an interrupted one */
    boolean isResume() {
        return !note.isEmpty();
    }

    /** Puts what the interrupted run had got to into a new run's context. */
    void carryInto(Map<String, Object> context) {
        if (point != null) {
            context.put("uberChecksPassed", point.uberChecksPassed());
        }
    }

    /**
     * What this run had done when it stopped.
     *
     * @param context the context the run ended with
     * @return the harness run's record, or the classic loop's actions, with what the attempts
     *         before this one did when this run was a resume
     */
    ResumePoint.Agent progress(Map<String, Object> context) {
        String earlier = point == null ? null : AgentResumeNote.earlierWork(point);
        int    passed  = context.get("uberChecksPassed") instanceof Integer count ? count : 0;
        if (context.get(AgentHarnessStep.RUN_RECORD) instanceof String directory) {
            return new ResumePoint.Agent(directory, List.of(), earlier, passed);
        }
        AgentState state = context.get("agentState") instanceof AgentState classic ? classic : null;
        return new ResumePoint.Agent(null, AgentResumeNote.actionsOf(state), earlier, passed);
    }
}
