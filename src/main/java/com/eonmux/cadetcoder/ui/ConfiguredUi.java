package com.eonmux.cadetcoder.ui;

import com.eonmux.cadetcoder.config.UiConfig;

import java.util.Objects;

/**
 * The interface settings and themes the console is drawn with, and who answers a confirmation in
 * the person's place.
 *
 * <h2>Why this is held for the whole process</h2>
 *
 * <p>The console is a device every class prints to, the way it prints to {@code System.out}, and
 * these preferences are asked for on every line it draws -- whether to colour it, whether it is
 * verbose enough to print, whether to stop and ask -- including the lines that report the failure
 * of something else. So the program hands them over once, at start-up, rather than to every
 * caller, each through the one method that sets it: {@link #adopt} as soon as the configuration
 * has been read, and {@link #answerInPlaceOfThePersonWith} once the command line has been
 * applied.</p>
 *
 * <p>Until then the console is drawn with the shipped settings, which are the ones in force while
 * the configuration has not been read, and nobody answers a confirmation in the person's place.
 * {@link #reset} puts it back that way, so a test starts from a known state rather than from
 * whatever the test before it handed over.</p>
 *
 * <p>Thread-safe: the settings and themes are published together, as one volatile pair, so a line
 * is never drawn with one run's settings and another's themes; who answers is a volatile field of
 * its own.</p>
 */
public final class ConfiguredUi {

    /** The settings and the themes drawn with them, handed over together. */
    private record Look(UiConfig settings, ActiveThemes themes) {

        /** The shipped settings, in force until the configuration has been read. */
        static Look shipped() {
            UiConfig shipped = new UiConfig();
            return new Look(shipped, new ActiveThemes(shipped));
        }
    }

    private static volatile Look                look = Look.shipped();
    private static volatile ConfirmationStandIn standIn;

    private ConfiguredUi() {
    }

    /**
     * Draws the console with the run's settings and themes from now on.
     *
     * @param settings the run's interface settings, read on every line
     * @param active   the run's themes
     */
    public static void adopt(UiConfig settings, ActiveThemes active) {
        look = new Look(Objects.requireNonNull(settings, "settings"),
                        Objects.requireNonNull(active, "active"));
    }

    /**
     * Hands over who answers a confirmation for the person, once the run's permission modes are
     * known.
     *
     * @param answers answers a confirmation when the permission mode lets the model decide
     */
    public static void answerInPlaceOfThePersonWith(ConfirmationStandIn answers) {
        standIn = Objects.requireNonNull(answers, "answers");
    }

    /**
     * Puts the console back as it is before start-up: the shipped settings and themes, and nobody
     * answering in the person's place.
     *
     * <p>For tests, which share one process and must not depend on which test ran first. The
     * program itself never calls it.</p>
     */
    public static void reset() {
        look    = Look.shipped();
        standIn = null;
    }

    /**
     * @return who answers a confirmation for the person when a model asked for the work, or
     *         {@code null} before the run's permission modes are known
     */
    static ConfirmationStandIn standIn() {
        return standIn;
    }

    /** @return the interface settings the console is drawn with */
    static UiConfig section() {
        return look.settings();
    }

    /** @return the themes the console is drawn with */
    static ActiveThemes themes() {
        return look.themes();
    }
}
