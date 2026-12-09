package com.eonmux.cadetcoder.harness.cadet;

import com.eonmux.cadetcoder.commands.AgentHarness;
import com.eonmux.cadetcoder.commands.AgentHarness.Verbosity;
import com.eonmux.cadetcoder.harness.loop.RunWatch;
import com.eonmux.cadetcoder.harness.run.RunOutcome;
import com.eonmux.cadetcoder.harness.run.RunRequest;

/**
 * The harness every agent runs under: {@link HarnessRun#standard}, told what the person sends while
 * the run goes on.
 *
 * <p>Stateless, and so thread-safe: each request gets a run of its own.</p>
 */
public final class StandardHarness implements AgentHarness {

    @Override
    public RunOutcome run(RunRequest request, Binding binding) {
        return HarnessRun.standard(binding.commands(), binding.settings(), watchFor(binding.verbosity()))
                         .hearing(binding.conversation())
                         .tellingWhereItKeepsItsRecord(binding.recordKept())
                         .on(request);
    }

    private static RunWatch watchFor(Verbosity verbosity) {
        return verbosity == Verbosity.VERBOSE ? TerminalWatch.verbose() : TerminalWatch.quiet();
    }
}
