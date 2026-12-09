package com.eonmux.cadetcoder;

import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.ui.Glyphs;

import com.eonmux.cadetcoder.ui.OutputFormatter;
/**
 * The short greeting shown when CadetCoder is started with no arguments.
 *
 * <p>Mirrors the interactive shell's welcome screen so both entry points describe the tool the same
 * way, and points at {@code --help} rather than reproducing the whole option reference.</p>
 *
 * <p>Thread-safe: it holds no state.</p>
 */
final class OnboardingBanner {

    /** Version string shown by the banner; kept in sync with the @Command version. */
    private static final String APP_VERSION = "1.0";

    private static final String[] GETTING_STARTED = {
        "",
        "Usage: cadet [OPTIONS] <command> [ARGS]",
        "       cadet \"<request in plain English>\"   (anything that is not a command"
        + " is sent to 'chat')",
        "",
        "Getting started:",
        "  cadet login                connect an AI provider, then 'cadet models select'",
        "  cadet -i                   open the interactive shell",
        "  cadet chat \"...\"           ask for an explanation or a change",
        "  cadet help                 list every command",
        "",
        "Configure: 'cadet config' lists every setting, 'cadet config <name> <value>' changes one"
    };

    private OnboardingBanner() {
    }

    /**
     * Prints the banner.
     *
     * @param config the effective configuration, used to show where settings live
     */
    static void print(Configuration config) {
        Glyphs glyphs = Glyphs.system();
        OutputFormatter.println(glyphs.headerMarker() + " CadetCoder " + APP_VERSION + " "
                                + glyphs.dash() + " AI-powered coding assistant" + glyphs.headerCloser());
        for (String line : GETTING_STARTED) {
            OutputFormatter.println(line);
        }
        OutputFormatter.println("           (stored in " + config.getBaseDir() + "/config.json)");
        OutputFormatter.println("Full option reference: cadet --help");
    }
}
