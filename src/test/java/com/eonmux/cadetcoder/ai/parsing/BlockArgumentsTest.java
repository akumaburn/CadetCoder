package com.eonmux.cadetcoder.ai.parsing;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class BlockArgumentsTest {

    @Test
    void anEmptyPayloadHasNoParameters() {
        assertThat(BlockArguments.read("", "read")).isEmpty();
    }

    @Test
    void aPayloadOfPairsIsReadAsPairsWithNumbersRecognised() {
        Map<String, Object> parameters = BlockArguments.read("file_path=a.txt, limit=10, ratio=0.5", "read");

        assertThat(parameters).containsEntry("file_path", "a.txt")
                              .containsEntry("limit", 10)
                              .containsEntry("ratio", 0.5);
    }

    @Test
    void aQuotedPayloadIsReadAsAShellLine() {
        Map<String, Object> parameters = BlockArguments.read("file_path=a.txt, note='hi'", "read");

        assertThat(parameters).containsEntry("file_path", "file_path=a.txt,");
    }

    @Test
    void proseWithACommaIsNotReadAsPairs() {
        Map<String, Object> parameters = BlockArguments.read("message=fix: nulls, and empties", "commit");

        assertThat(parameters).containsEntry("message", "message=fix: nulls, and empties");
    }

    @Test
    void aShellLineIsReadAsTheCommandItWillBeDispatchedTo() {
        Map<String, Object> parameters = BlockArguments.read("src -R", "list");

        assertThat(parameters).containsEntry("path", "src").containsEntry("recursive", true);
    }

    @Test
    void theMapIsTheCallersToChange() {
        Map<String, Object> parameters = BlockArguments.read("a.txt", "read");

        parameters.put("extra", 1);

        assertThat(parameters).containsEntry("extra", 1);
    }
}
