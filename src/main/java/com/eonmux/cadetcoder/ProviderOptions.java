package com.eonmux.cadetcoder;

import com.eonmux.cadetcoder.config.AiConfig;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import picocli.CommandLine.Option;

/**
 * The global options that choose the model provider for one run, and how they are applied.
 *
 * <p>Mixed into {@link Main}'s command beside {@link GlobalOptions}. The field names are what
 * picocli shows as each option's parameter label, so they are part of the help text.</p>
 *
 * <p>Not thread-safe: picocli fills it, and the run that parsed it applies it, on one thread.</p>
 */
final class ProviderOptions {

    /** The warning printed when a key is given on the command line. */
    private static final String KEY_ON_COMMAND_LINE =
            "--provider-key puts the key in this machine's process list and your shell "
            + "history. Prefer the provider's environment variable, or 'login'.";

    @Option (names = {"--chat-template"},
             description = "Chat template to use (e.g., plain, chatml, alpaca, llama2, llama3, openchat, deepseek)")
    private String chatTemplate;

    // Connector/provider selection (opencode-style connectors + models.dev catalog)
    @Option (names = {"--provider"},
             description = "AI provider/connector id (e.g. anthropic, openai, openrouter, google, xai, "
                           + "amazon-bedrock, azure, github-copilot, groq, deepseek)")
    private String provider;

    @Option (names = {"--provider-key"},
             description = "API key for the selected --provider. Visible to anyone who can list "
                           + "processes and kept in shell history; prefer the provider's environment "
                           + "variable, or 'login', which reads the key without echoing it")
    private String providerKey;

    /**
     * Writes each option that was given into the AI settings, and says so.
     *
     * @param ai the AI section of the effective configuration
     */
    void applyTo(AiConfig ai) {
        if (isGiven(chatTemplate)) {
            ai.setChatTemplate(chatTemplate);
            OutputFormatter.printInfo("Using chat template: " + chatTemplate);
        }
        if (isGiven(provider)) {
            ai.setProvider(provider);
            OutputFormatter.printInfo("Using AI provider: " + provider);
        }
        if (isGiven(providerKey)) {
            applyProviderKey(ai);
        }
    }

    /**
     * Stores the key given on the command line, and says once, at the point it happens, where it
     * has been left. A key on the command line is in the process list for as long as the run lasts
     * and in the shell's history afterwards, and the tool documents everywhere else that it never
     * reads a credential this way. Kept because CI has no terminal to type one at, but the person
     * who typed it deserves to be told.
     */
    private void applyProviderKey(AiConfig ai) {
        OutputFormatter.printWarning(KEY_ON_COMMAND_LINE);
        String targetProvider = isGiven(provider) ? provider : ai.getProvider();
        if (isGiven(targetProvider)) {
            ai.saveProviderApiKey(targetProvider, providerKey);
        }
    }

    private static boolean isGiven(String value) {
        return value != null && !value.isEmpty();
    }
}
