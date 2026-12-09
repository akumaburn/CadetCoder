package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.ContextWindow;
import com.eonmux.cadetcoder.config.AiConfig;
import com.eonmux.cadetcoder.config.ConfigStore;
import com.eonmux.cadetcoder.ui.CommandUsage;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.ui.OutputRouter;
import com.eonmux.cadetcoder.ui.UnifiedOutput;

/**
 * The input window a person gives by hand for a model the catalog does not describe: read as
 * typed, asked for, shown, saved and removed.
 *
 * <p>Changes the run's configuration; not for concurrent use.</p>
 */
final class ModelWindowSetting {

    /** The word that removes a window given by hand. */
    static final String CLEAR = "clear";

    /** How often an unreadable window is asked for again before the assumption is kept. */
    private static final int WINDOW_ATTEMPTS = 3;

    /** The run's configuration, which a window given by hand is written to. */
    private final ConfigStore   config;
    /** How many tokens each model accepts, and whether that figure is published. */
    private final ContextWindow windows;

    /**
     * @param config  the run's configuration, which a window given by hand is written to
     * @param windows how many tokens each model accepts, and whether that figure is published
     */
    ModelWindowSetting(ConfigStore config, ContextWindow windows) {
        this.config  = config;
        this.windows = windows;
    }

    /**
     * {@code models context [<tokens>|clear]} - shows, sets or clears the window of the model in use.
     *
     * @param args the arguments, the first being {@code context}
     * @return the exit code
     */
    int context(String[] args) {
        AiConfig ai = config.getConfig().getAi();
        if (ai.getProvider() == null || ai.getProvider().isBlank()
            || ai.getModel() == null || ai.getModel().isBlank()) {
            OutputFormatter.printError("No model is active, so there is no window to give.");
            OutputFormatter.printInfo("Choose one first with '" + CommandUsage.prefix()
                                      + "models select'.");
            return 1;
        }
        String key = AiConfig.modelWindowKey(ai.getProvider(), ai.getModel());
        if (args.length < 2) {
            printWindow();
            OutputFormatter.printInfo("Give it with '" + CommandUsage.prefix()
                    + "models context <tokens>', or remove it with '" + CommandUsage.prefix()
                    + "models context " + CLEAR + "'.");
            return 0;
        }
        String given = args[1];
        return CLEAR.equalsIgnoreCase(given) ? clear(ai, key) : give(ai, key, given);
    }

    private int clear(AiConfig ai, String key) {
        if (!ai.removeModelWindow(key)) {
            OutputFormatter.printInfo("No window was given for " + key + "; nothing changed.");
            printWindow();
            return 0;
        }
        return save("The window given for " + key + " is removed.");
    }

    private int give(AiConfig ai, String key, String given) {
        int tokens = windowOf(given);
        if (tokens <= 0) {
            refuseWindow(given);
            return 1;
        }
        ai.giveModelWindow(key, tokens);
        return save(String.format("%s takes %,d input tokens.", key, tokens));
    }

    /** Saves a change to the windows given by hand, and says what is in force now. */
    private int save(String done) {
        if (!config.saveChoice("ai.modelContextTokens")) {
            OutputFormatter.printError("Could not save the configuration; the window applies "
                                       + "to this run only.");
            return 1;
        }
        OutputFormatter.printSuccess(done);
        printWindow();
        return 0;
    }

    /** Prints the window in force and where it comes from. */
    void printWindow() {
        ContextWindow.Window window = windows.current(config.getConfig().getAi());
        UnifiedOutput.printf("  Window:   %,d input tokens (%s)%n", window.tokens(), window.source());
    }

    /**
     * Reads a window as typed.
     *
     * @param typed the text, which may group its digits with commas or underscores
     * @return the number of tokens, or {@code -1} when the text is not a positive whole number
     */
    static int windowOf(String typed) {
        if (typed == null) {
            return -1;
        }
        String digits = typed.trim().replace(",", "").replace("_", "");
        if (digits.isEmpty() || !digits.chars().allMatch(Character::isDigit)) {
            return -1;
        }
        try {
            int tokens = Integer.parseInt(digits);
            return tokens > 0 ? tokens : -1;
        } catch (NumberFormatException tooLarge) {
            return -1;
        }
    }

    /**
     * Says that the text typed is not a window.
     *
     * @param typed the text as typed
     */
    static void refuseWindow(String typed) {
        OutputFormatter.printError("'" + typed + "' is not a window: give the number of input "
                                   + "tokens, for example 131072.");
    }

    /**
     * Asks the window of a model the catalog does not describe, when none was given for it before.
     *
     * <p>Without an answer the window is assumed, and every prompt is cut to fit the assumption.
     * The person choosing a model on their own server is the one who knows what it was started
     * with.</p>
     *
     * @param providerId the connector chosen
     * @param model      the model chosen
     * @return the window given, or {@code null} to keep what is published, given or assumed
     */
    Integer askWindowOf(String providerId, String model) {
        String key = AiConfig.modelWindowKey(providerId, model);
        if (config.getConfig().getAi().getModelContextTokens().containsKey(key)
            || windows.isPublished(providerId, model)) {
            return null;
        }
        String question = String.format("No context window is published for %s. How many input "
                                        + "tokens does it take? (Enter assumes %,d): ",
                                        key, ContextWindow.DEFAULT_TOKENS);
        for (int attempt = 0; attempt < WINDOW_ATTEMPTS; attempt++) {
            String typed = OutputRouter.getInstance().getUserInput(question);
            if (typed == null || typed.isBlank()) {
                return null;
            }
            int tokens = windowOf(typed);
            if (tokens > 0) {
                return tokens;
            }
            refuseWindow(typed.trim());
        }
        OutputFormatter.printInfo("The window stays assumed; give it later with '"
                                  + CommandUsage.prefix() + "models context <tokens>'.");
        return null;
    }
}
