package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.config.PermissionMode;
import com.eonmux.cadetcoder.config.SecurityConfig;
import com.eonmux.cadetcoder.ui.Glyphs;

import java.util.ArrayList;
import java.util.List;

/**
 * What the shell has on screen before anybody types: the banner, and a resumed session's
 * conversation.
 *
 * <h2>Why these are lines rather than printing</h2>
 *
 * <p>The shell's constructor takes over the process's output routing, so anything it writes straight
 * into the transcript cannot be checked -- "does the banner still say how to reach the help" --
 * without starting a terminal UI. Returned as lines they are ordinary values, and the shell's only
 * part in it is opening a region and appending them.</p>
 */
final class ShellWelcome {

    /** How many restored turns are replayed into the scrollback at most. */
    static final int REPLAYED_TURNS = 200;

    /** How a restored turn by the person was recorded. */
    private static final String USER_PREFIX = "User: ";

    /** How a restored turn by the model was recorded. */
    private static final String AI_PREFIX = "AI: ";

    /**
     * What the banner says about this run.
     *
     * @param version    what this build calls itself
     * @param workingDir where commands will run
     * @param sessionId  which session this is, already resolved to something printable
     */
    record Opening(String version, String workingDir, String sessionId) {
    }

    private ShellWelcome() {
    }

    /**
     * The opening banner.
     *
     * @param opening  the build, the working directory and the session
     * @param glyphs   the marker set for this terminal
     * @param security what this run has been forbidden; {@code null} means nothing is known and
     *                 therefore nothing is claimed
     * @return the lines, in order
     */
    static List<String> banner(Opening opening, Glyphs glyphs, SecurityConfig security) {
        return banner(opening, glyphs, security, null);
    }

    /**
     * The opening banner, for a session whose permission mode is known.
     *
     * <p>The mode is asked for separately because it need not be the configuration's: a session
     * started with {@code --permissions read-only} is read-only whatever
     * {@code security.readOnlyMode} says, and one started with {@code --permissions ask} is not.</p>
     *
     * @param opening  the build, the working directory and the session
     * @param glyphs   the marker set for this terminal
     * @param security what this run has been forbidden, or {@code null}
     * @param mode     the session's permission mode, or {@code null} to go by {@code security}
     * @return the lines, in order
     */
    static List<String> banner(Opening opening, Glyphs glyphs, SecurityConfig security,
                               PermissionMode mode) {
        List<String> out = new ArrayList<>();
        out.add(glyphs.headerMarker() + " CadetCoder " + opening.version() + " " + glyphs.dash()
                + " AI-powered coding assistant" + glyphs.headerCloser());
        out.add("");
        out.addAll(gettingStarted(glyphs));
        out.add("");
        out.add("Working dir: " + opening.workingDir());
        out.add("Session: " + opening.sessionId() + "  " + glyphs.dash()
                + "  '/session list' to see earlier ones, '/session new' to start fresh");
        String restrictions = restrictionsIn(security, mode);
        if (!restrictions.isEmpty()) {
            out.add(glyphs.warningMarker() + " Restricted: " + restrictions);
        }
        out.add("");
        return out;
    }

    /** The banner's "Getting started" block: how to talk, how to run, and the keys. */
    private static List<String> gettingStarted(Glyphs glyphs) {
        return List.of(
                "Getting started:",
                "  " + glyphs.bullet() + " Just type to talk to the AI " + glyphs.dash()
                + " e.g. \"explain how sessions are stored\"",
                "  " + glyphs.bullet() + " Start with '/' to run a command " + glyphs.dash()
                + " '/help' is the whole reference, '/help <name>' explains one command",
                "  " + glyphs.bullet()
                + " '/login' connects a provider, '/models select' picks a model",
                "  " + glyphs.bullet() + " F1 help  " + glyphs.bullet()
                + "  F5 what is running  " + glyphs.bullet() + "  Tab view panes  "
                + glyphs.bullet() + "  Ctrl+L clear  " + glyphs.bullet() + "  Ctrl+Q quit",
                "  " + glyphs.bullet() + " Shift+Tab changes who approves commands and edits "
                + glyphs.dash() + " '/permissions' lists the modes",
                "  " + glyphs.bullet() + " Drag to select, holding at an edge to reach further  "
                + glyphs.bullet() + "  F4 select mode");
    }

    /**
     * What this run has been forbidden, in one line.
     *
     * <h2>Why the banner carries this at all</h2>
     *
     * <p>Each of these changes what the tool will agree to do, and none of them otherwise leaves a
     * mark on screen: a session started read-only looks exactly like an ordinary one until a write
     * is refused. They can also come from the configuration file rather than the command line, so
     * the user need not have chosen any of them in this run to be working under them -- which is
     * precisely the case where being told is worth a line.</p>
     *
     * <p>Absent when nothing is restricted. A line that is always there is a line nobody reads.</p>
     *
     * @param security what this run has been forbidden, or {@code null}
     * @param mode     the session's permission mode, or {@code null} to go by {@code security}
     * @return the restrictions, comma-separated, or {@code ""} when there are none
     */
    private static String restrictionsIn(SecurityConfig security, PermissionMode mode) {
        if (security == null) {
            return "";
        }
        List<String> on = new ArrayList<>(2);
        boolean readOnly = mode == null ? security.isReadOnlyMode() : mode == PermissionMode.READ_ONLY;
        if (readOnly) {
            on.add("read-only (nothing in the project is changed)");
        }
        if (security.isSandboxMode()) {
            on.add("sandbox (bash limited to allowed programs)");
        }
        // Not security.allowOutsideProject: files are confined to the project by default, so that
        // restriction is the ordinary state rather than one worth a line.
        return String.join(", ", on);
    }

    /**
     * Renders a restored history as transcript lines.
     *
     * @param history the restored entries, recorded as {@code "User: ..."} / {@code "AI: ..."}
     * @param max     how many of the most recent turns to show
     * @param glyphs  the marker set for this terminal
     * @return the lines to append, empty when there is nothing to replay
     */
    static List<String> resumedConversation(List<String> history, int max, Glyphs glyphs) {
        if (history == null || history.isEmpty()) {
            return List.of();
        }
        int dropped = Math.max(0, history.size() - Math.max(1, max));

        List<String> out = new ArrayList<>();
        out.add(glyphs.headerMarker() + " Resumed conversation" + glyphs.headerCloser());
        if (dropped > 0) {
            // Stated rather than left to be inferred from a conversation that appears to begin
            // mid-sentence. The model still has these; only the scrollback is trimmed.
            out.add(dropped + " earlier turn"
                    + (dropped == 1 ? "" : "s") + " not shown; the model still has them.");
        }
        out.add("");
        for (String entry : history.subList(dropped, history.size())) {
            if (entry != null && !entry.isBlank()) {
                out.add(turnLine(entry));
                out.add("");
            }
        }
        out.add("Session resumes here.");
        out.add("");
        return out;
    }

    /**
     * One restored turn, as the live transcript would have shown it.
     *
     * <p>Recorded with a speaker prefix. Turned back into the marker the live transcript uses, so a
     * restored turn reads like one from this session rather than a quoted log of one.</p>
     */
    private static String turnLine(String entry) {
        if (entry.startsWith(USER_PREFIX)) {
            return "> " + entry.substring(USER_PREFIX.length());
        }
        if (entry.startsWith(AI_PREFIX)) {
            return entry.substring(AI_PREFIX.length());
        }
        return entry;
    }
}
