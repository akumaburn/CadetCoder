package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.session.ResumePoint;

import java.util.Objects;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Makes the command a resumed run runs in, one new instance per resume.
 *
 * <p>A new instance because a run keeps its state in the command running it, and a resume starts a
 * run of its own; see {@link ResumeCommand}.</p>
 *
 * @param chats   makes the chat a resumed chat runs in
 * @param agents  makes the agent a resumed agent runs in
 * @param loops   makes the loop a resumed loop runs in, given the kind of the resume point
 *                ({@link ResumePoint#LOOP} or {@link ResumePoint#LOOPFRESH})
 * @param workers makes the command a resumed workers run runs in
 */
public record ResumableRuns(Supplier<ChatCommand> chats, Supplier<AgentCommand> agents,
                            Function<String, LoopCommand> loops, Supplier<WorkersCommand> workers) {

    /** Refuses a missing maker, which would fail only when that kind of run is resumed. */
    public ResumableRuns {
        Objects.requireNonNull(chats, "chats");
        Objects.requireNonNull(agents, "agents");
        Objects.requireNonNull(loops, "loops");
        Objects.requireNonNull(workers, "workers");
    }
}
