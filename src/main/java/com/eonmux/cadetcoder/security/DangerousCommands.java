package com.eonmux.cadetcoder.security;

import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The verbs CadetCoder runs only when the person at the terminal allows them, and the one place
 * that decides.
 *
 * <p>Two classes named {@code SecurityValidator} each kept a private copy of this list.
 * {@link com.eonmux.cadetcoder.ai.parsing.SecurityValidator} screens what the model proposes;
 * {@link SecurityValidator} is the gate {@code bash} passes through before a process is started.
 * They were written apart and drifted apart: the screen knew {@code chmod}, {@code chown},
 * {@code halt}, {@code init}, {@code useradd}, {@code userdel}, {@code iptables}, {@code ufw},
 * {@code mount}, {@code umount} and {@code fsck}, the gate knew {@code killall}, {@code pkill} and
 * the {@code mkfs.ext4} family, and neither knew the other's. A verb was therefore too dangerous
 * for the model to suggest and safe enough for the user to run, or the reverse, depending only on
 * which file had been edited more recently.</p>
 *
 * <h2>What belongs here</h2>
 *
 * <p>A verb whose accidental use cannot be undone from inside this tool. The gate puts the verb
 * to the person at the terminal rather than judging its arguments, because it cannot tell
 * {@code rm -rf build} from {@code rm -rf ~} with any confidence, and guessing wrong in that
 * direction is the expensive one. The safety check under {@code auto} approval is a model too, so
 * it is not asked: the person sees the whole line and decides. When nobody can be asked, as in a
 * worker, the line is refused.</p>
 */
public final class DangerousCommands {

    /**
     * Verbs held for the person by name.
     *
     * <p>Grouped by what they destroy, and complete within each group: a list that names
     * {@code useradd} and {@code userdel} but not {@code usermod}, or {@code shutdown} and
     * {@code halt} but not {@code poweroff}, is a list of what one author happened to recall
     * rather than a rule.</p>
     */
    private static final Set<String> NAMES = Set.of(
            // files and filesystems
            "rm", "del", "delete", "format", "fdisk", "dd", "mkfs", "fsck", "mount", "umount",
            // the machine
            "shutdown", "reboot", "halt", "poweroff", "init",
            // running processes
            "killall", "pkill", "systemctl", "service",
            // identity and privilege
            "sudo", "su", "passwd", "useradd", "userdel", "usermod", "chown",
            // the network's front door
            "iptables", "nft", "ufw", "firewall", "firewall-cmd");

    /**
     * Verbs that are ordinary work in one form and harmful in another, so a person or the safety
     * check decides from the whole line.
     *
     * <p>{@code chmod} was refused by name with {@code chown}. {@code chmod +x scripts/reset.sh}
     * is how a script that was just written becomes runnable, and refusing it left a run unable
     * to finish its own work. {@code chmod -R 777 ~} and a setuid bit are what the review is for.</p>
     */
    private static final Map<String, String> REVIEWED = Map.of(
            "chmod", "'chmod' changes file permissions, so whether this one is safe depends on "
                     + "its mode and its files");

    /**
     * {@code mkfs} names one program per filesystem.
     *
     * <p>The gate used to enumerate {@code mkfs.ext4}, {@code mkfs.ext3}, {@code mkfs.xfs} and
     * {@code mkfs.btrfs}, which is a list of the filesystems whoever wrote it thought of;
     * {@code mkfs.vfat} formats a disk exactly as thoroughly. The family is the rule.</p>
     */
    private static final String MAKE_FILESYSTEM_PREFIX = "mkfs.";

    private DangerousCommands() {
    }

    /**
     * Reduces a command token to the lower-cased basename of the program it names, dropping any
     * directory prefix and surrounding quotes. This is what closes the obvious bypass: {@code rm},
     * {@code /bin/rm}, {@code /usr/bin/rm} and {@code "rm"} all reduce to {@code rm}.
     *
     * <p>Both separators are honoured, so a Windows-style path
     * ({@code C:\Windows\System32\format.com}) reduces the same way on any platform.</p>
     *
     * @param token a token from a command line; {@code null} reduces to the empty string
     * @return the lower-cased basename, possibly empty when the token names no program
     */
    public static String baseName(String token) {
        if (token == null) {
            return "";
        }
        String candidate = token.replace("\"", "").replace("'", "");
        int    separator = Math.max(candidate.lastIndexOf('/'), candidate.lastIndexOf('\\'));
        if (separator >= 0) {
            candidate = candidate.substring(separator + 1);
        }
        return candidate.toLowerCase(Locale.ROOT);
    }

    /**
     * Whether a token names a program that runs only when the person allows it.
     *
     * @param token a token from a command line, path-qualified or not
     * @return {@code true} when the program it names is on the list
     */
    public static boolean isDangerous(String token) {
        String name = baseName(token);
        return NAMES.contains(name) || name.startsWith(MAKE_FILESYSTEM_PREFIX);
    }

    /**
     * @param token a token from a command line
     * @return whether the program it names is run only after review; see {@link #REVIEWED}
     */
    public static boolean isReviewed(String token) {
        return REVIEWED.containsKey(baseName(token));
    }

    /**
     * @param token a token naming a reviewed program
     * @return why the program is reviewed, as a clause for the reviewer
     */
    public static String whyReviewed(String token) {
        return REVIEWED.getOrDefault(baseName(token), "it needs review");
    }

    /**
     * The held verbs a whole command line names, in the order they appear.
     *
     * <p>Applying {@link #isDangerous} to a command line means splitting it first, and the split has
     * to be the same one every time: whitespace and the shell operators that end one program and
     * start another, so {@code ls; rm -rf /} is two programs rather than one token that matches
     * nothing. Two callers had written that split out -- and a third screened the line with
     * {@code contains}, which is wrong in both directions at once: it misses {@code ls;rm -rf /},
     * and it flags {@code git format-patch}, {@code git add .} (the {@code dd} in "add") and
     * {@code echo $result} (the {@code su} in "result"). The split belongs beside the list it is
     * a way of consulting.</p>
     *
     * @param commandLine the command as written; {@code null} and blank name nothing
     * @return the held programs the line names, reduced to their basenames; empty when none
     */
    public static java.util.List<String> referencedBy(String commandLine) {
        if (commandLine == null) {
            return java.util.List.of();
        }
        java.util.List<String> found = new java.util.ArrayList<>();
        for (String raw : commandLine.split(TOKEN_SEPARATORS)) {
            String name = baseName(raw);
            if (!name.isEmpty() && isDangerous(name)) {
                found.add(name);
            }
        }
        return found;
    }

    /**
     * Whether a command line names any held program.
     *
     * @param commandLine the command as written; {@code null} and blank name nothing
     * @return {@code true} when at least one held program is named anywhere on the line
     */
    public static boolean isReferencedBy(String commandLine) {
        return !referencedBy(commandLine).isEmpty();
    }

    /**
     * What ends one program on a command line and starts another: whitespace, and the shell
     * operators that separate commands rather than belonging to one.
     */
    private static final String TOKEN_SEPARATORS = "[\\s;|&()<>=]+";

    /**
     * The held verbs, for callers that need to state the rule rather than apply it.
     *
     * @return an immutable view of the names; the {@code mkfs.} family is matched by
     *         {@link #isDangerous} and is not enumerated here
     */
    public static Set<String> names() {
        return NAMES;
    }
}
