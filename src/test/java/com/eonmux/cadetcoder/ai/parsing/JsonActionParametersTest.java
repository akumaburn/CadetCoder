package com.eonmux.cadetcoder.ai.parsing;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class JsonActionParametersTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void nestedParametersAreConvertedToJavaValues() throws JsonProcessingException {
        Map<String, Object> parameters = JsonActionParameters.of(json(
            "{\"action\": \"read\", \"parameters\": {\"file_path\": \"a.txt\", \"limit\": 5, \"ratio\": 0.5,"
            + " \"force\": true, \"tags\": [\"x\"], \"opts\": {\"k\": \"v\"}, \"none\": null}}"), "action");

        assertThat(parameters).containsEntry("file_path", "a.txt")
                              .containsEntry("limit", 5)
                              .containsEntry("ratio", 0.5)
                              .containsEntry("force", true)
                              .containsEntry("tags", List.of("x"))
                              .containsEntry("opts", Map.of("k", "v"))
                              .containsEntry("none", null);
    }

    @Test
    void recognisedTopLevelFieldsAreParametersButDoNotOverrideNestedOnes() throws JsonProcessingException {
        Map<String, Object> parameters = JsonActionParameters.of(json(
            "{\"command\": \"grep\", \"pattern\": \"TODO\", \"limit\": 9, \"params\": {\"limit\": 3}, \"colour\": \"red\"}"),
            "command");

        assertThat(parameters).containsEntry("pattern", "TODO")
                              .containsEntry("limit", 3)
                              .doesNotContainKeys("command", "colour");
    }

    @Test
    void aFileAliasBecomesTheFilePath() throws JsonProcessingException {
        assertThat(JsonActionParameters.of(json("{\"action\": \"read\", \"file\": \" a.txt \"}"), "action"))
            .containsEntry("file_path", "a.txt");
        assertThat(JsonActionParameters.of(json("{\"action\": \"read\", \"paths\": [\"\", \"b.txt\"]}"), "action"))
            .containsEntry("file_path", "b.txt");
    }

    @Test
    void aGivenFilePathIsKept() throws JsonProcessingException {
        assertThat(JsonActionParameters.of(json("{\"action\": \"read\", \"file_path\": \"a.txt\", \"file\": \"b.txt\"}"), "action"))
            .containsEntry("file_path", "a.txt");
    }

    @Test
    void theFirstKeyPresentAndNotNullIsChosen() throws JsonProcessingException {
        JsonNode node = json("{\"tool\": null, \"command\": \"ls\"}");

        assertThat(JsonActionParameters.firstPresentKey(node, "action", "tool", "command")).isEqualTo("command");
        assertThat(JsonActionParameters.firstPresent(node, "action", "tool", "command").asText()).isEqualTo("ls");
        assertThat(JsonActionParameters.firstPresent(node, "action")).isNull();
    }

    private static JsonNode json(String text) throws JsonProcessingException {
        return MAPPER.readTree(text);
    }
}
