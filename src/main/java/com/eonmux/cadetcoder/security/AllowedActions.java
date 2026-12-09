package com.eonmux.cadetcoder.security;

import com.eonmux.cadetcoder.config.SecurityConfig;

/**
 * The single expression of what {@code security.allowedActions} permits.
 *
 * <h2>Why this is not a check each agent path writes for itself</h2>
 *
 * <p>The setting names the only commands an agent may run.
 * {@code ai.parsing.SecurityValidator#validateAction} screens the classic {@code chat} loop, but
 * the default {@code agent} harness never consults that validator: it reads an action, builds a
 * {@code CommandInvocation} and runs it. A check written into one path would leave a user who
 * narrowed the list to {@code read} and {@code search} narrowing nothing on the other.</p>
 *
 * <p>Both paths ask here, so the answer cannot differ between them, and a third path added later
 * has one obvious place to ask.</p>
 *
 * <h2>What the setting names</h2>
 *
 * <p>This tool's own action names, such as {@code read}, {@code write} and {@code bash}. It is not a
 * list of shell programs; {@code security.allowedCommands} is that list, and it screens what
 * {@code bash} may start.</p>
 *
 * <h2>Why it fails closed</h2>
 *
 * <p>An empty list is the shipped default and means no narrowing. When the configuration file could
 * not be read, the list in force is that default standing in for one the user may have narrowed,
 * so nothing is permitted until the file can be read again.</p>
 *
 * <p>Stateless and thread-safe.</p>
 */
public final class AllowedActions {

    private AllowedActions() {
    }

    /**
     * Whether an action may run at all.
     *
     * @param security   the security settings, whose {@code allowedActions} is read
     * @param actionName this tool's name for the action, such as {@code bash}
     * @return {@code true} when the list is empty, or when it names this action; {@code false}
     *         whatever the list when the configuration file could not be read
     */
    public static boolean permits(SecurityConfig security, String actionName) {
        if (security.isFileUnreadable()) {
            // The file may narrow the list, and nobody can say to what: nothing is permitted.
            return false;
        }
        String[] allowed = security.getAllowedActions();
        if (allowed.length == 0) {
            // The shipped default. No list means no narrowing, rather than nothing permitted.
            return true;
        }
        if (actionName == null || actionName.isBlank()) {
            return false;
        }
        String asked = actionName.trim().toLowerCase();
        for (String entry : allowed) {
            if (entry != null && asked.equals(entry.trim().toLowerCase())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Why an action may not run.
     *
     * @param security   the security settings, whose {@code allowedActions} is read
     * @param actionName this tool's name for the action
     * @return a sentence naming the action and the setting, or {@code null} when it may run
     */
    public static String reasonToRefuse(SecurityConfig security, String actionName) {
        if (permits(security, actionName)) {
            return null;
        }
        String asked = actionName == null || actionName.isBlank() ? "" : actionName.trim();
        if (security.isFileUnreadable()) {
            return "Action '" + asked + "' is refused: the configuration file could not be read, so"
                   + " security.allowedActions is unknown";
        }
        return "Action '" + asked + "' is not in security.allowedActions";
    }
}
