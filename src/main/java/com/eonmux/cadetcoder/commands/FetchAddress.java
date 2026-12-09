package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.commands.IterativeCommand.StepResult;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.util.WebAddress;

import java.util.Map;

/**
 * Where a {@code webfetch} goes: the URL it was given, checked and normalised, or asked for again.
 *
 * <p>A URL arrives three ways -- in the arguments, typed in answer to "what URL?", or chosen when a
 * placeholder was offered a real address in its place -- and each is held to the same checks, so a
 * placeholder or a scheme-less URL fails with clear guidance instead of a generic "Failed to fetch"
 * later. The SSRF screen in {@link PageFetch} remains the final guard. Not thread-safe; used by one
 * step machine at a time.</p>
 */
final class FetchAddress {

    /** The question asked once a URL is settled and nothing yet says what to do with the page. */
    static final String ASK_FOR_PROMPT =
            "What would you like me to analyze or do with the content from this URL?";

    private static final String ASK_FOR_VALID_URL =
            "Please provide a valid URL (must start with http:// or https:// and have a valid domain):";

    private final LoggingCommandSupport log;

    /**
     * @param log where the checks narrate themselves
     */
    FetchAddress(LoggingCommandSupport log) {
        this.log = log;
    }

    /**
     * A URL given in the arguments, checked.
     *
     * @param url     the normalised URL, or {@code null} when it was refused
     * @param refusal what to report, or {@code null} when the URL may be fetched
     */
    record Checked(String url, StepResult refusal) {
    }

    /**
     * Whether a reply to a yes/no question is a yes.
     *
     * @param reply what was answered, or {@code null}
     * @return whether it was {@code y}, {@code yes}, or begins with {@code yes }
     */
    static boolean saidYes(String reply) {
        String answer = reply == null ? "" : reply.trim().toLowerCase();
        return answer.equals("y") || answer.equals("yes") || answer.startsWith("yes ");
    }

    /**
     * Checks the URL given in the arguments, which nobody is asked to correct.
     *
     * @param rawUrl  the URL as given
     * @param context the step context, for the refusal
     * @return the normalised URL, or the refusal
     */
    Checked given(String rawUrl, Map<String, Object> context) {
        if (WebAddress.isPlaceholderURL(rawUrl)) {
            String suggestion = WebAddress.substitutePlaceholderURL(rawUrl);
            log.logWarning("Placeholder URL", "Detected placeholder URL: " + rawUrl);
            OutputFormatter.printError(
                    "The URL provided appears to be a placeholder: " + rawUrl
                    + "\nDid you mean: " + suggestion + " ? Please supply a real URL.");
            return new Checked(null, StepResult.failure(
                    "Error: placeholder URL provided: " + rawUrl, context));
        }
        String                    targetUrl  = normalized(rawUrl);
        WebAddress.ValidationResult validation = WebAddress.validateURL(targetUrl);
        if (!validation.isValid()) {
            log.logErrorQuietly("URL validation", "Invalid URL: " + validation.getMessage());
            OutputFormatter.printError("Invalid URL: " + validation.getMessage());
            return new Checked(null, StepResult.failure(
                    "Error: invalid URL: " + validation.getMessage(), context));
        }
        return new Checked(targetUrl, null);
    }

    /**
     * The {@code get_url} step: takes the URL typed in answer to "what URL?".
     *
     * @param context the step context
     * @param reply   what was typed
     * @return the question to ask next
     */
    StepResult fromReply(Map<String, Object> context, String reply) {
        if (reply == null || reply.trim().isEmpty()) {
            return StepResult.failure("No URL provided, cancelled", context);
        }
        String providedUrl = reply.trim();
        if (WebAddress.isPlaceholderURL(providedUrl)) {
            return offerSubstitute(providedUrl, context);
        }
        String                    normalizedUrl = normalized(providedUrl);
        WebAddress.ValidationResult validation    = WebAddress.validateURL(normalizedUrl);
        if (!validation.isValid()) {
            log.logError("URL validation", "Invalid URL: " + validation.getMessage());
            return StepResult.continuing("Invalid URL: " + validation.getMessage(), context,
                    "The URL you provided is invalid: " + validation.getMessage()
                    + "\n" + ASK_FOR_VALID_URL);
        }
        return accepted(normalizedUrl, context);
    }

    /** Offers a real address in place of a placeholder, and asks whether to use it. */
    private StepResult offerSubstitute(String providedUrl, Map<String, Object> context) {
        String suggestion = WebAddress.substitutePlaceholderURL(providedUrl);
        log.logWarning("Placeholder URL", "Detected placeholder URL: " + providedUrl);
        log.logStep("URL substitution", "Substituting with: " + suggestion);

        context.put("step", "confirm_placeholder_substitution");
        context.put("originalUrl", providedUrl);
        context.put("suggestedUrl", suggestion);
        return StepResult.continuing("Placeholder URL detected", context,
                "The URL you provided appears to be a placeholder: " + providedUrl
                + "\nWould you like to use this real URL instead: " + suggestion + "? (yes/no)");
    }

    /**
     * The {@code confirm_placeholder_substitution} step: takes the offered address or the original.
     *
     * @param context the step context
     * @param reply   the answer to the offer
     * @return the question to ask next
     */
    StepResult fromSubstitution(Map<String, Object> context, String reply) {
        String chosenUrl = (String) context.get(saidYes(reply) ? "suggestedUrl" : "originalUrl");
        if (chosenUrl == null || chosenUrl.trim().isEmpty()) {
            context.put("step", "get_url");
            return StepResult.continuing("No URL available", context, ASK_FOR_VALID_URL);
        }
        String                    normalizedChosenUrl = normalized(chosenUrl);
        WebAddress.ValidationResult validation          = WebAddress.validateURL(normalizedChosenUrl);
        if (!validation.isValid()) {
            log.logError("URL validation", "Invalid URL: " + validation.getMessage());
            context.put("step", "get_url");
            return StepResult.continuing("Invalid URL: " + validation.getMessage(), context,
                    "The URL is invalid: " + validation.getMessage() + "\n" + ASK_FOR_VALID_URL);
        }
        return accepted(normalizedChosenUrl, context);
    }

    /** Settles on a URL a person gave, with the defaults a typed URL carries, and asks the prompt. */
    private static StepResult accepted(String url, Map<String, Object> context) {
        context.put("url", url);
        context.put("forceFlag", false);
        context.put("timeoutSec", WebFetchOptions.DEFAULT_TIMEOUT);
        context.put("step", "get_prompt");
        return StepResult.continuing("URL: " + url, context, ASK_FOR_PROMPT);
    }

    /** The URL normalised, saying so when that changed it. */
    private String normalized(String url) {
        String normalizedUrl = WebAddress.normalizeURL(url);
        if (!normalizedUrl.equals(url)) {
            log.logStep("URL normalization", "Normalized URL: " + normalizedUrl);
            OutputFormatter.printInfo("Normalized URL: " + normalizedUrl);
        }
        return normalizedUrl;
    }
}
