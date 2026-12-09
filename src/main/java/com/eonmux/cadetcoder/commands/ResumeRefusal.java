package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.agents.WorkerRegistry;
import com.eonmux.cadetcoder.session.ResumePoint;

import java.util.Optional;

/**
 * Why a resume point cannot be carried on now.
 *
 * <p>Checked before anything starts, so that a refusal leaves the point to try again. Stateless and
 * thread-safe.</p>
 */
final class ResumeRefusal {

    private ResumeRefusal() {
    }

    /**
     * @param point   where the run stopped
     * @param workers the session's workers run, which a resumed workers run must not start beside
     * @return the reason, or empty when the run can start
     */
    static Optional<String> of(ResumePoint point, WorkerRegistry workers) {
        if (point.kind() == null) {
            return Optional.of("The saved point does not say what kind of run it was.");
        }
        String[] args = point.arguments().toArray(new String[0]);
        return switch (point.kind()) {
            case ResumePoint.CHAT -> ofChat(point);
            case ResumePoint.AGENT -> ofAgent(point, args);
            case ResumePoint.LOOP, ResumePoint.LOOPFRESH -> ofLoop(point, args);
            case ResumePoint.WORKERS -> ofWorkers(workers);
            default -> Optional.of("This CadetCoder cannot resume a run of kind '" + point.kind()
                                   + "'.");
        };
    }

    private static Optional<String> ofChat(ResumePoint point) {
        return point.chat() == null || isBlank(point.chat().request())
               ? Optional.of("The interrupted chat has no request to carry on.")
               : Optional.empty();
    }

    private static Optional<String> ofAgent(ResumePoint point, String[] args) {
        return point.agent() == null || isBlank(AgentOptions.parse(args).taskDescription())
               ? Optional.of("The interrupted agent has no task to carry on.")
               : Optional.empty();
    }

    private static Optional<String> ofLoop(ResumePoint point, String[] args) {
        String unreadable = point.loop() == null ? "it holds no pass"
                                                 : LoopCommand.Options.read(args).refusal();
        return unreadable == null ? Optional.empty() : Optional.of(
                "The interrupted loop cannot be read back: " + unreadable);
    }

    private static Optional<String> ofWorkers(WorkerRegistry workers) {
        return workers.active().isPresent()
               ? Optional.of("Workers are already running. Use `workers "
                             + "wait` or `workers stop`, then resume again.")
               : Optional.empty();
    }

    private static boolean isBlank(String text) {
        return text == null || text.isBlank();
    }
}
