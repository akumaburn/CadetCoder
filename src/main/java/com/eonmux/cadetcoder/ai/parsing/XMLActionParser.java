package com.eonmux.cadetcoder.ai.parsing;

import com.eonmux.cadetcoder.util.Ticker;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parsing strategy that handles XML-style action tags.
 * This serves as a fallback when AI uses XML format instead of JSON or ACTION blocks.
 * 
 * Expected formats:
 * <action>command_name arg1 arg2</action>
 * <action command="command_name" file_path="path">reasoning</action>
 * <action><command>read</command><file_path>src/Main.java</file_path><reasoning>Read file</reasoning></action>
 */
public final class XMLActionParser implements ParsingStrategy {
    
    // Simple action tag with content
    private static final Pattern SIMPLE_ACTION_PATTERN = Pattern.compile(
        "<action>\\s*(.+?)\\s*</action>",
        Pattern.CASE_INSENSITIVE | Pattern.DOTALL
    );
    
    // Action tag with attributes
    private static final Pattern ATTRIBUTED_ACTION_PATTERN = Pattern.compile(
        "<action\\s+([^>]+)>\\s*(.*?)\\s*</action>",
        Pattern.CASE_INSENSITIVE | Pattern.DOTALL
    );
    
    // Structured XML action with nested elements
    private static final Pattern STRUCTURED_ACTION_PATTERN = Pattern.compile(
        "<action>\\s*(<.+?>.*?</.*?>)+\\s*</action>",
        Pattern.CASE_INSENSITIVE | Pattern.DOTALL
    );
    
    // The <action> wrapper and its children, so the children can be extracted on their own.
    private static final Pattern ACTION_WRAPPER_PATTERN = Pattern.compile(
        "\\s*<action>\\s*(.*?)\\s*</action>\\s*",
        Pattern.CASE_INSENSITIVE | Pattern.DOTALL
    );

    // XML element pattern for extracting nested elements
    private static final Pattern XML_ELEMENT_PATTERN = Pattern.compile(
        "<(\\w+)>\\s*(.*?)\\s*</\\1>",
        Pattern.CASE_INSENSITIVE | Pattern.DOTALL
    );
    
    // Attribute pattern for parsing attributes
    private static final Pattern ATTRIBUTE_PATTERN = Pattern.compile(
        "(\\w+)\\s*=\\s*[\"']([^\"']*)[\"']",
        Pattern.CASE_INSENSITIVE
    );
    
    /** Confidence for an action read from child elements, each naming what it holds. */
    private static final double STRUCTURED_CONFIDENCE = 0.8;

    /** Confidence for an action read from a tag's attributes. */
    private static final double ATTRIBUTED_CONFIDENCE = 0.7;

    /** Confidence for an action inferred from a tag's plain text. */
    private static final double SIMPLE_CONFIDENCE = 0.5;

    /** What the time a parse took is measured on. */
    private final Ticker ticker;

    /** @param ticker what the time a parse took is measured on */
    public XMLActionParser(Ticker ticker) {
        this.ticker = Objects.requireNonNull(ticker, "ticker");
    }

    @Override
    public ParsedResponse parse(String response, ParsingContext context) {
        long startTime = ticker.nanos();
        if (response == null || response.trim().isEmpty()) {
            return ParsedResponse.emptyResponse(ParsedResponse.ParsingStrategy.XML_ACTION, response,
                                                ticker.since(startTime).toMillis());
        }
        List<ParsedAction> actions = actionsIn(response, context);
        if (actions.isEmpty()) {
            return new ParsedResponse.Builder(ParsedResponse.ParseResult.FORMAT_ERROR,
                                            ParsedResponse.ParsingStrategy.XML_ACTION, response)
                .addError("No valid XML action tags found")
                .addError("Expected format: <action>command arg1 arg2</action> or <action command=\"cmd\">reasoning</action>")
                .setProcessingTime(ticker.since(startTime).toMillis())
                .build();
        }
        return new ParsedResponse.Builder(ParsedResponse.ParseResult.SUCCESS,
                                          ParsedResponse.ParsingStrategy.XML_ACTION, response)
            .addActions(actions)
            .setConfidence(ActionValidation.averageConfidence(actions))
            .setProcessingTime(ticker.since(startTime).toMillis())
            .build();
    }

    /** The actions of the most explicit tag form the reply uses: elements, then attributes, then text. */
    private List<ParsedAction> actionsIn(String response, ParsingContext context) {
        List<ParsedAction> actions = parseStructuredXML(response, context);
        if (actions.isEmpty()) {
            actions = parseAttributedActions(response, context);
        }
        if (actions.isEmpty()) {
            actions = parseSimpleActions(response, context);
        }
        return actions;
    }

    private List<ParsedAction> parseStructuredXML(String response, ParsingContext context) {
        List<ParsedAction> actions = new ArrayList<>();
        Matcher structuredMatcher = STRUCTURED_ACTION_PATTERN.matcher(response);
        while (structuredMatcher.find()) {
            // The CHILDREN of <action>, not the whole match. extractXMLElements uses a
            // backreference, so given the wrapper it matches <action>...</action> itself first and
            // resumes past it -- finding exactly one element, named "action", and never the
            // <command> that is required.
            String actionContent = withoutActionWrapper(structuredMatcher.group());
            ParsedAction action = parseStructuredActionContent(actionContent, context);
            if (action != null) {
                actions.add(action);
            }
        }
        return actions;
    }

    private ParsedAction parseStructuredActionContent(String actionContent, ParsingContext context) {
        Map<String, String> elements = extractXMLElements(actionContent);
        String command = elements.get("command");
        if (command == null || command.trim().isEmpty()) {
            return null;
        }
        command = command.toLowerCase().trim();
        return validated(command, ActionTagElements.parametersIn(elements), context)
            .setReasoning(ActionTagElements.reasoningIn(elements))
            .setConfidence(STRUCTURED_CONFIDENCE)
            .addMetadata("parser", "xml_structured")
            .addMetadata("elements_found", elements.keySet().toString())
            .build();
    }

    /** Strips a surrounding {@code <action>} … {@code </action>} so its children can be matched. */
    private static String withoutActionWrapper(String actionBlock) {
        Matcher wrapper = ACTION_WRAPPER_PATTERN.matcher(actionBlock);
        return wrapper.matches() ? wrapper.group(1) : actionBlock;
    }

    private static Map<String, String> extractXMLElements(String xmlContent) {
        Map<String, String> elements = new HashMap<>();
        Matcher elementMatcher = XML_ELEMENT_PATTERN.matcher(xmlContent);
        while (elementMatcher.find()) {
            elements.put(elementMatcher.group(1).toLowerCase(), elementMatcher.group(2).trim());
        }
        return elements;
    }

    private List<ParsedAction> parseAttributedActions(String response, ParsingContext context) {
        List<ParsedAction> actions = new ArrayList<>();
        Matcher attributedMatcher = ATTRIBUTED_ACTION_PATTERN.matcher(response);
        while (attributedMatcher.find()) {
            ParsedAction action = parseAttributedAction(attributedMatcher.group(1),
                                                        attributedMatcher.group(2), context);
            if (action != null) {
                actions.add(action);
            }
        }
        return actions;
    }

    /** An action whose command and parameters are attributes; the tag's text is the rationale. */
    private ParsedAction parseAttributedAction(String attributesStr, String content, ParsingContext context) {
        Map<String, String> attributes = extractAttributes(attributesStr);
        String command = attributes.get("command");
        if (command == null || command.trim().isEmpty()) {
            return null;
        }
        command = command.toLowerCase().trim();

        Map<String, Object> parameters = new HashMap<>();
        for (Map.Entry<String, String> entry : attributes.entrySet()) {
            if (!entry.getKey().equals("command")) {
                parameters.put(entry.getKey(), entry.getValue());
            }
        }
        return validated(command, parameters, context)
            .setReasoning(content.trim())
            .setConfidence(ATTRIBUTED_CONFIDENCE)
            .addMetadata("parser", "xml_attributed")
            .addMetadata("attributes", attributes.toString())
            .build();
    }

    private static Map<String, String> extractAttributes(String attributesStr) {
        Map<String, String> attributes = new HashMap<>();
        Matcher attributeMatcher = ATTRIBUTE_PATTERN.matcher(attributesStr);
        while (attributeMatcher.find()) {
            attributes.put(attributeMatcher.group(1).toLowerCase(), attributeMatcher.group(2));
        }
        return attributes;
    }

    private List<ParsedAction> parseSimpleActions(String response, ParsingContext context) {
        List<ParsedAction> actions = new ArrayList<>();
        Matcher simpleMatcher = SIMPLE_ACTION_PATTERN.matcher(response);
        while (simpleMatcher.find()) {
            ParsedAction action = parseSimpleActionContent(simpleMatcher.group(1).trim(), context);
            if (action != null) {
                actions.add(action);
            }
        }
        return actions;
    }

    /** An action inferred from a tag's text, which is kept whole as the rationale. */
    private ParsedAction parseSimpleActionContent(String actionContent, ParsingContext context) {
        String command = ActionTagProse.commandIn(actionContent, context);
        if (command == null) {
            return null;
        }
        return validated(command, ActionTagProse.parametersIn(actionContent, command, context), context)
            .setReasoning(actionContent)
            .setConfidence(SIMPLE_CONFIDENCE)
            .addMetadata("parser", "xml_simple")
            .addMetadata("original_content", actionContent)
            .build();
    }

    /**
     * An action for the command and parameters, with its validation recorded. A tag is read more
     * loosely than a block, so a missing path is something to infer rather than a defect.
     */
    private static ParsedAction.Builder validated(String command, Map<String, Object> parameters,
                                                  ParsingContext context) {
        ParsedAction.ValidationResult validation =
                ActionValidation.ofInferredAction(command, parameters, context);
        String message = validation == ParsedAction.ValidationResult.REQUIRES_INFERENCE
                ? "Command '" + command + "' requires parameter inference"
                : ActionValidation.messageFor(validation, command);
        return new ParsedAction.Builder(command)
            .setParameters(parameters)
            .setValidation(validation, message);
    }

    @Override
    public String getStrategyName() {
        return "XML Action Parser";
    }
    
    @Override
    public int getPriority() {
        return 3; // After the ACTION block, JSON and the vendors' own tool-call notations
    }

    /**
     * An {@code <action>} tag is written, not inferred, so it stays a structured parse.
     *
     * <h2>Why this is stated rather than left to the default</h2>
     *
     * <p>The default answer is drawn from the priority number, and this strategy's number moved when
     * the tool-call notations took the slot above it. Left to the default, a written {@code <action>}
     * tag would have become a fallback -- skipped entirely whenever any other structured strategy had
     * already produced actions -- because of a renumbering that says nothing about how the action was
     * arrived at.</p>
     */
    @Override
    public boolean isFallbackStrategy() {
        return false;
    }
    
    @Override
    public boolean canHandle(String response) {
        return response != null && 
               (response.contains("<action>") || response.contains("<action "));
    }
    
    @Override
    public double getExpectedConfidence() {
        return 0.6; // Medium confidence for XML inference
    }
    
    @Override
    public String getParsingErrorDetails(String response) {
        return "Failed to parse XML action format. Expected formats:\n" +
               "<action>command arg1 arg2</action>\n" +
               "<action command=\"read\" file_path=\"file.txt\">Read the file</action>\n" +
               "<action><command>read</command><file_path>file.txt</file_path><reasoning>Read file</reasoning></action>";
    }
    
    @Override
    public String[] getExampleFormats() {
        return new String[] {
            "<action>read src/Main.java</action>",
            "<action command=\"grep\" pattern=\"class.*\" path=\"src/\">Find class definitions</action>",
            "<action><command>write</command><file_path>output.txt</file_path><content>Hello World</content><reasoning>Create output file</reasoning></action>"
        };
    }
}