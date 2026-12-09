package com.eonmux.cadetcoder.ai.parsing;

import com.eonmux.cadetcoder.util.Ticker;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.Iterator;
import java.util.Map;
import java.util.Objects;

/**
 * Parsing strategy that handles JSON-formatted AI responses.
 *
 * <p>No prompt asks for this format. It reads a model that writes it anyway, and runs after the
 * ACTION block strategy: a reply can quote a JSON object, or carry one as an ACTION block's
 * content, and that object is not an action.</p>
 *
 * Expected format:
 * {
 *   "action": "command_name",
 *   "parameters": {
 *     "file_path": "path/to/file",
 *     "additional_param": "value"
 *   },
 *   "reasoning": "Brief explanation",
 *   "confidence": 0.95
 * }
 */
public final class JSONSchemaParser implements ParsingStrategy {

    /** Safe to share between threads once configured. */
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    /** The gate {@code bash} consults before it starts a process. */
    private final com.eonmux.cadetcoder.security.SecurityValidator gate;

    /** What the time a parse took is measured on. */
    private final Ticker ticker;

    /**
     * @param gate   the gate {@code bash} consults before it starts a process
     * @param ticker what the time a parse took is measured on
     */
    public JSONSchemaParser(com.eonmux.cadetcoder.security.SecurityValidator gate, Ticker ticker) {
        this.gate   = gate;
        this.ticker = Objects.requireNonNull(ticker, "ticker");
    }

    @Override
    public ParsedResponse parse(String response, ParsingContext context) {
        long startTime = ticker.nanos();
        if (response == null || response.trim().isEmpty()) {
            return ParsedResponse.emptyResponse(ParsedResponse.ParsingStrategy.JSON_SCHEMA, response,
                                                ticker.since(startTime).toMillis());
        }
        for (String jsonText : JsonCandidates.in(response)) {
            ParsedResponse result = parseCandidate(jsonText, response, context, startTime);
            if (result != null && result.isSuccessful()) {
                return result;
            }
        }
        return new ParsedResponse.Builder(ParsedResponse.ParseResult.FORMAT_ERROR,
                                        ParsedResponse.ParsingStrategy.JSON_SCHEMA, response)
            .addError("No valid JSON structure found in response")
            .addError("Expected format: {\"action\": \"command\", \"parameters\": {...}, \"reasoning\": \"...\", \"confidence\": 0.95}")
            .setProcessingTime(ticker.since(startTime).toMillis())
            .build();
    }

    /**
     * Reads one candidate object as an action.
     *
     * @return the result, or {@code null} when the candidate is not JSON at all; the next candidate
     *         is tried then, as it is for an object that is no action
     */
    private ParsedResponse parseCandidate(String jsonText, String response, ParsingContext context,
                                          long startTime) {
        try {
            return parseJSONNode(OBJECT_MAPPER.readTree(jsonText), response, context, startTime);
        } catch (JsonProcessingException notJson) {
            return null;
        }
    }

    /**
     * Reads an object as an action.
     *
     * <p>The action label is taken from {@code action}, then {@code tool}, then {@code command}. The
     * KEY that supplied it is tracked so that, when a model uses {@code command} (or {@code tool}) as
     * the verb, that same field is not also re-absorbed as a parameter -- and conversely a sibling
     * flat {@code command} string for a bash action (e.g.
     * {@code {"action":"bash","command":"rm -rf /"}}) reaches parameters where the security
     * validator can see it, instead of being mistaken for the verb or silently dropped.</p>
     */
    private ParsedResponse parseJSONNode(JsonNode rootNode, String originalResponse,
                                         ParsingContext context, long startTime) {
        String actionKey = JsonActionParameters.firstPresentKey(rootNode, "action", "tool", "command");
        if (actionKey == null) {
            return validationError(originalResponse, "Missing required 'action' field", startTime);
        }
        String command = rootNode.get(actionKey).asText().toLowerCase().trim();
        if (command.isEmpty()) {
            return validationError(originalResponse, "Empty 'action' field", startTime);
        }

        Map<String, Object> parameters = JsonActionParameters.of(rootNode, actionKey);
        ParsedAction.ValidationResult validation = validateCommand(command, parameters, context);
        return new ParsedResponse.Builder(ParsedResponse.ParseResult.SUCCESS,
                                          ParsedResponse.ParsingStrategy.JSON_SCHEMA, originalResponse)
            .addAction(actionFor(rootNode, command, parameters, validation))
            .setConfidence(calculateOverallConfidence(declaredConfidence(rootNode), validation, rootNode))
            .setProcessingTime(ticker.since(startTime).toMillis())
            .build();
    }

    /** The action an object describes, at the confidence it declares. */
    private static ParsedAction actionFor(JsonNode rootNode, String command, Map<String, Object> parameters,
                                          ParsedAction.ValidationResult validation) {
        return new ParsedAction.Builder(command)
            .setParameters(parameters)
            .setReasoning(reasoningIn(rootNode))
            .setConfidence(declaredConfidence(rootNode))
            .setValidation(validation, ActionValidation.messageFor(validation, command))
            .addMetadata("parser", "json_schema")
            .addMetadata("json_structure", analyzeJSONStructure(rootNode))
            .build();
    }

    /** The confidence an object declares, full confidence when it declares none. */
    private static double declaredConfidence(JsonNode rootNode) {
        return rootNode.has("confidence") ? rootNode.get("confidence").asDouble(1.0) : 1.0;
    }

    private ParsedResponse validationError(String originalResponse, String error, long startTime) {
        return new ParsedResponse.Builder(ParsedResponse.ParseResult.VALIDATION_ERROR,
                                          ParsedResponse.ParsingStrategy.JSON_SCHEMA, originalResponse)
            .addError(error)
            .setProcessingTime(ticker.since(startTime).toMillis())
            .build();
    }

    private static String reasoningIn(JsonNode rootNode) {
        if (rootNode.has("reasoning")) {
            return rootNode.get("reasoning").asText();
        }
        return rootNode.has("reason") ? rootNode.get("reason").asText() : "";
    }

    private ParsedAction.ValidationResult validateCommand(String command, Map<String, Object> parameters,
                                                                 ParsingContext context) {
        ParsedAction.ValidationResult validation =
                ActionValidation.ofWrittenAction(command, parameters, context);
        if (validation == ParsedAction.ValidationResult.VALID && isDangerousCommand(command, parameters)) {
            return ParsedAction.ValidationResult.SECURITY_RISK;
        }
        return validation;
    }

    /**
     * Whether this action proposes a shell line the gate refuses outright.
     *
     * <p>The gate is {@link com.eonmux.cadetcoder.security.SecurityValidator#screenCommand}, the
     * check {@code bash} passes through before it starts a process. This parser kept a list of its
     * own, then the shared list of dangerous programs, and a verdict of {@code SECURITY_RISK} drops
     * the action before it runs. A line naming {@code rm} or {@code sudo} is put to the person by
     * the gate; marked here, it was refused without anybody being asked, and the model was told
     * its format was wrong. Only what the gate itself refuses -- a line with no program, or one
     * sandbox mode forbids -- is a security risk here. Which verbs the shell runner answers to is
     * {@link ParsedAction}'s question for the same reason: an earlier copy knew {@code bash} and
     * {@code execute}, and {@code run} went unscreened.</p>
     */
    private boolean isDangerousCommand(String command, Map<String, Object> parameters) {
        String line = ParsedAction.shellCommandLineOf(command, parameters);
        if (line == null || line.isBlank()) {
            return false;
        }
        com.eonmux.cadetcoder.security.SecurityValidator.CommandScreening verdict =
                gate.screenCommand(line);
        return !verdict.allowed() && !verdict.reconsiderable();
    }

    private static String analyzeJSONStructure(JsonNode rootNode) {
        StringBuilder analysis = new StringBuilder("Fields present: ");
        Iterator<String> fieldNames = rootNode.fieldNames();
        while (fieldNames.hasNext()) {
            analysis.append(fieldNames.next()).append(' ');
        }
        return analysis.toString().trim();
    }

    /**
     * The reply's confidence: what the model declared, scaled by the validation outcome, raised a
     * tenth for an object that carries every documented field.
     */
    private static double calculateOverallConfidence(double declaredConfidence,
                                                     ParsedAction.ValidationResult validation,
                                                     JsonNode rootNode) {
        double confidence = ActionValidation.penalized(declaredConfidence, validation);
        if (rootNode.has("action") && rootNode.has("parameters")
            && rootNode.has("reasoning") && rootNode.has("confidence")) {
            confidence = Math.min(1.0, confidence * 1.1);
        }
        return Math.max(0.0, Math.min(1.0, confidence));
    }

    @Override
    public String getStrategyName() {
        return "JSON Schema Parser";
    }
    
    @Override
    public int getPriority() {
        return 1; // After the ACTION block, which the chat prompt asks for instead of JSON
    }
    
    @Override
    public boolean canHandle(String response) {
        return response != null && 
               (response.contains("\"action\"") || 
                response.contains("```json") ||
                (response.trim().startsWith("{") && response.trim().endsWith("}")));
    }
    
    @Override
    public double getExpectedConfidence() {
        return 0.9; // High confidence for well-structured JSON
    }
    
    @Override
    public String getParsingErrorDetails(String response) {
        return "Failed to parse JSON structure. Expected format:\n" +
               "{\n" +
               "  \"action\": \"command_name\",\n" +
               "  \"parameters\": {\n" +
               "    \"file_path\": \"path/to/file\",\n" +
               "    \"additional_param\": \"value\"\n" +
               "  },\n" +
               "  \"reasoning\": \"Brief explanation\",\n" +
               "  \"confidence\": 0.95\n" +
               "}";
    }
    
    @Override
    public String[] getExampleFormats() {
        return new String[] {
            "{\n  \"action\": \"read\",\n  \"parameters\": {\"file_path\": \"src/Main.java\"},\n  \"reasoning\": \"Read the main class\",\n  \"confidence\": 0.95\n}",
            "{\n  \"action\": \"grep\",\n  \"parameters\": {\"pattern\": \"class.*\", \"path\": \"src/\"},\n  \"reasoning\": \"Find class definitions\",\n  \"confidence\": 0.9\n}",
            "{\n  \"action\": \"write\",\n  \"parameters\": {\"file_path\": \"output.txt\", \"content\": \"Hello World\"},\n  \"reasoning\": \"Create output file\",\n  \"confidence\": 0.95\n}"
        };
    }
}