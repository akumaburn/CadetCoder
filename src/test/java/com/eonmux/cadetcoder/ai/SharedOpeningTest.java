package com.eonmux.cadetcoder.ai;

import com.eonmux.cadetcoder.agents.WorkerPool;
import com.eonmux.cadetcoder.commands.CommandCatalog;
import com.eonmux.cadetcoder.prompts.PromptTemplateEngine;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Where the opening every loop's system prompt shares ends.
 *
 * <p>Every loop's system prompt opens with the operating principles and the command list, so that a
 * provider can reuse that opening across a chat, an agent run and a worker. A provider that caches
 * only what the request marks reuses it only when a marker sits exactly at its end, so the end has
 * to be found in the prompt as it will be sent: after the full command list, after a worker's
 * shorter one, and nowhere at all in a prompt that does not open this way.</p>
 */
class SharedOpeningTest {

    /** What a loop's own prompt adds after the shared opening. */
    private static final String REST = "\n\n# Chat Command Prompt\n" + "R".repeat(3000);

    @Test
    void theOpeningEndsAfterTheCommandList(@TempDir Path home) {
        SystemPromptProvider principles = principles(home);
        String opening = principles.compose(
                CommandCatalog.promptBlock(CommandCatalog.coreCommands(WorkerPool.DEFAULT_CONCURRENCY)));

        assertThat(shared(principles).lengthIn(opening + REST)).isEqualTo(opening.length());
    }

    @Test
    void aWorkersOpeningEndsAfterTheWorkerList(@TempDir Path home) {
        SystemPromptProvider principles = principles(home);
        String worker = principles.compose(CommandCatalog.promptBlock(CommandCatalog.workerCommands()));

        assertThat(shared(principles).lengthIn(worker + REST)).isEqualTo(worker.length());
    }

    @Test
    void aPromptWithoutTheListHasNoOpeningToMark(@TempDir Path home) {
        SystemPromptProvider principles = principles(home);
        SharedOpening        shared     = shared(principles);
        String opening = principles.compose(
                CommandCatalog.promptBlock(CommandCatalog.coreCommands(WorkerPool.DEFAULT_CONCURRENCY)));

        assertThat(shared.lengthIn(principles.compose("Explain this code."))).isZero();
        assertThat(shared.lengthIn(null)).isZero();
        // Nothing follows the opening, so the marker at the end of the system prompt already covers it.
        assertThat(shared.lengthIn(opening)).isZero();
        // A block of blank text is refused by Anthropic, and the refusal names no cache field, so no
        // retry without markers would follow it.
        assertThat(shared.lengthIn(opening + "\n\n")).isZero();
        assertThat(shared.split(null)).isEmpty();
    }

    @Test
    void aPromptIsCutWhereTheOpeningEndsIntoPartsThatAreThePromptUnchanged(@TempDir Path home) {
        SystemPromptProvider principles = principles(home);
        SharedOpening        shared     = shared(principles);
        String opening = principles.compose(
                CommandCatalog.promptBlock(CommandCatalog.coreCommands(WorkerPool.DEFAULT_CONCURRENCY)));
        String plain   = principles.compose("Explain this code.");

        assertThat(shared.split(opening + REST)).containsExactly(opening, REST);
        assertThat(shared.split(plain)).as("no opening to cut at").containsExactly(plain);
    }

    /** The opening as the program finds it: after the principles, one of the real command lists. */
    private static SharedOpening shared(SystemPromptProvider principles) {
        return new SharedOpening(principles, CommandCatalog::openingBlocks);
    }

    /** The principles every real opening starts with, over a prompt directory of the test's own. */
    private static SystemPromptProvider principles(Path home) {
        return new SystemPromptProvider(new PromptTemplateEngine(home));
    }
}
