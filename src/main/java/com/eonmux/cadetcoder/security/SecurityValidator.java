package com.eonmux.cadetcoder.security;

import com.eonmux.cadetcoder.config.SecurityConfig;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Security validator for file access and command execution.
 *
 * <p><b>Scope.</b> These checks are defence-in-depth against an LLM's mistakes -- a model that
 * proposes {@code rm -rf /} or {@code cat /etc/shadow} because it misread the task -- and a
 * confirmation aid for the user reviewing what was proposed. They are NOT a sandbox. A command
 * line is read by {@link ShellCommandLine}, which recovers its structure but performs no expansion,
 * so anyone deliberately trying to evade them can (variables, here-documents, an interpreter
 * reading from stdin, a wrapper script). What cannot be read is reported as
 * {@link CommandScreening#unclear} rather than guessed at. Treat a pass as "nothing obviously
 * destructive was spotted", never as a guarantee that the command is harmless; real isolation has
 * to come from the process/OS the tool runs under.</p>
 *
 * <p>Thread-safe as far as the configuration it reads is: an instance holds only final fields,
 * and each check reads the security settings when it runs. The project root is the working
 * directory when it is built.</p>
 */
public final class SecurityValidator {

    /**
     * What sandbox mode permits when the user has not said.
     *
     * <p>Named, because it is the default for {@code security.allowedCommands} rather than the
     * answer: a user who sets that list is narrowing what the sandbox allows, and this is what
     * decides when they have not.</p>
     */
    static final Set<String> DEFAULT_SANDBOX_COMMANDS = Set.of(
            "echo", "pwd", "cd", "ls", "dir", "cat", "type", "grep", "find",
            "git", "mvn", "npm", "yarn", "python", "java", "javac", "node");

    private final Path              projectRoot;
    private final CredentialFiles   credentials;
    private final FileAccessRules   fileRules;
    private final CommandLineScreen commandLineScreen;

    /**
     * Rules for a run that reads the default settings file.
     *
     * @param security the security settings, read on every check
     */
    public SecurityValidator(SecurityConfig security) {
        this(security, new CredentialFiles(null));
    }

    /**
     * Rules for a run that reads the settings file {@code --config} named.
     *
     * @param security        the security settings, read on every check
     * @param namedConfigFile the settings file {@code --config} named, protected like the default one
     */
    public SecurityValidator(SecurityConfig security, Path namedConfigFile) {
        this(security, new CredentialFiles(Objects.requireNonNull(namedConfigFile, "namedConfigFile")));
    }

    private SecurityValidator(SecurityConfig security, CredentialFiles credentials) {
        this.projectRoot       = Paths.get(System.getProperty("user.dir")).toAbsolutePath().normalize();
        this.credentials       = credentials;
        this.fileRules         = new FileAccessRules(security, credentials, projectRoot);
        this.commandLineScreen = new CommandLineScreen(security, credentials, fileRules::allows);
    }

    /**
     * The project the rules confine the tools to: the run's working directory when the rules were
     * made, against which every relative path the rules judge is resolved.
     *
     * @return the absolute, normalised project root
     */
    public Path projectRoot() {
        return projectRoot;
    }

    /**
     * Why the tools will not open a file, written for the one who asked.
     *
     * <p>"Access to file path not allowed" did not say that {@code .env} is refused for holding
     * credentials, so the model went on to look for another way to read it, and a {@code multiread}
     * that ran out of lines listed it with the files it would have read next.</p>
     *
     * @param filePath the file asked for
     * @return the reason, or {@code null} when the file may be opened
     */
    public String whyFileIsRefused(String filePath) {
        if (isFileAccessAllowed(filePath)) {
            return null;
        }
        if (isSensitiveCredentialFile(filePath)) {
            return "it is a protected credential file, which CadetCoder does not read. Ask the user "
                   + "for any value you need from it";
        }
        return ruleThatRefuses(filePath);
    }

    /**
     * Which file rule refuses a path, in words the person at the terminal reads.
     *
     * <p>Asked when the person is to decide whether one action may open the path anyway, so it
     * names the rule and gives no advice to the model.</p>
     *
     * @param filePath the file asked for
     * @return the rule, or {@code null} when the file may be opened
     */
    public String whyFileIsHeld(String filePath) {
        if (isFileAccessAllowed(filePath)) {
            return null;
        }
        List<String> rules = new ArrayList<>();
        if (isSensitiveCredentialFile(filePath)) {
            rules.add("it is a protected credential file");
        }
        rules.addAll(fileRules.rulesThatRefuse(filePath));
        return named(rules);
    }

    /**
     * Every rule other than the credential rule that refuses a path, joined with "; ".
     *
     * <p>Every one is named, because a yes lifts all of them: a person told only that a file is
     * outside the project would not know it is also in a protected system location.</p>
     */
    private String ruleThatRefuses(String filePath) {
        return named(fileRules.rulesThatRefuse(filePath));
    }

    /** @return the rules joined with "; ", or the general rule when none could be named */
    private static String named(List<String> rules) {
        return rules.isEmpty() ? "CadetCoder's file rules do not allow access to it"
                               : String.join("; ", rules);
    }

    /**
     * Why {@code read} will not show a file, or {@code null} when it will.
     *
     * <p>{@code read} shows a dotenv file with its values hidden, so a file that is refused only
     * for being one is not refused here. Writing, editing and searching it are still refused.</p>
     *
     * @param filePath the file asked for
     * @return the reason, or {@code null} when {@code read} shows the file, masked or not
     */
    public String whyReadIsRefused(String filePath) {
        return isReadMasked(filePath) ? null : whyFileIsRefused(filePath);
    }

    /**
     * Whether {@code read} shows this file only with its values hidden.
     *
     * <p>True for a dotenv file, such as {@code .env} or {@code .env.local}, that every rule but
     * the credential rule allows. A file under {@code .ssh}, a key and CadetCoder's own
     * configuration stay refused whatever they are called, and so does a {@code .env} that is a
     * link to one of them.</p>
     *
     * @param filePath the file asked for
     * @return whether the file is shown masked
     */
    public boolean isReadMasked(String filePath) {
        return fileRules.isReadMasked(filePath);
    }

    /**
     * Validates if a file path is safe to access
     *
     * @param filePath The file path to validate
     * @return true if the path is safe, false otherwise
     */
    public boolean isFileAccessAllowed(String filePath) {
        return fileRules.allows(filePath);
    }

    /**
     * Determines whether a path points at a well-known credential / secret file
     * (e.g. ~/.m2/settings.xml, ~/.aws/credentials, SSH private keys, .env, key
     * material in any container) that must never be read, written, or echoed.
     *
     * <p>The match is performed on the NORMALIZED resolved path: the basename is
     * checked against a set of well-known credential file names, a relative
     * suffix (e.g. ".m2/settings.xml") is matched against the path tail, and any
     * key-material or dotenv file is denied. A raw substring is intentionally NOT
     * used so that an in-project file whose directory merely contains a token is
     * not blocked.
     *
     * @param filePath the path to inspect (raw or resolved)
     * @return true if the path is a sensitive credential file
     */
    public boolean isSensitiveCredentialFile(String filePath) {
        return credentials.isCredentialFile(filePath);
    }

    /**
     * Normalized-path variant of {@link #isSensitiveCredentialFile(String)}.
     *
     * @param path an already-normalized absolute path
     * @return true if the path is a sensitive credential file
     */
    public boolean isSensitiveCredentialFile(Path path) {
        return credentials.isCredentialFile(path);
    }

    /**
     * Whether a shell command references a well-known credential / secret file
     * (e.g. ~/.m2/settings.xml, ~/.aws/credentials, an SSH private key, a *.pem
     * file). The shell runner ({@code bash}) consults this so a command cannot read
     * or echo secrets that {@link #isFileAccessAllowed(String)} already blocks for the
     * file commands: {@code cat ~/.m2/settings.xml} through bash is refused exactly as
     * {@code read ~/.m2/settings.xml} is.
     *
     * <p>Best-effort defense-in-depth, not a full shell parser: tokens are unquoted,
     * {@code '~'}-expanded and matched against the credential denylist literally and as
     * globs; command substitution and variable expansion hide the target and are not
     * followed. See {@link CredentialReferences}.</p>
     *
     * @param command the shell command line to inspect
     * @return true if any token references a protected credential file
     */
    public boolean commandReferencesCredentialFile(String command) {
        return CredentialReferences.inCommand(command, credentials);
    }

    /**
     * Validates if a command is safe to execute
     *
     * @param command The command to validate
     * @return true if the command is safe, false otherwise
     */
    public boolean isCommandExecutionAllowed(String command) {
        return screenCommand(command).allowed();
    }

    /**
     * What a screen made of a command line, and whether anything may reconsider it.
     *
     * <p>The distinction is the whole point. A line that names {@code rm} is held because of what
     * it does, and only the person at the terminal may let it run: the model that proposed it does
     * not get a second opinion from another model. A line whose program is built out of a variable
     * is held because this checker cannot SEE what it does, which is a different statement and one
     * that something with more context -- a person at the terminal, or the model in {@code auto}
     * approval -- is entitled to settle. Collapsing the two into a boolean is what made every
     * refusal final and unexplained.</p>
     *
     * <p>A refusal nothing may overturn is left only for a line that names no program, and for a
     * program sandbox mode does not list, because the person set sandbox mode.</p>
     *
     * @param allowed        whether the line may run
     * @param reason         why not, in words meant for whoever has to act on it; empty when allowed
     * @param reconsiderable whether the refusal is "cannot tell" rather than "will not"
     * @param personOnly     whether only the person at the terminal may reconsider it, never the
     *                       model and never a {@code --force} given in advance
     */
    public record CommandScreening(boolean allowed, String reason, boolean reconsiderable,
                                   boolean personOnly) {

        /** @return a line that passed every screen */
        public static CommandScreening ok() {
            return new CommandScreening(true, "", false, false);
        }

        /** @return a refusal nothing may overturn: the line cannot run, or sandbox mode forbids it */
        public static CommandScreening refused(String reason) {
            return new CommandScreening(false, reason, false, false);
        }

        /** @return a refusal that rests on what could not be determined, not on what was found */
        public static CommandScreening unclear(String reason) {
            return new CommandScreening(false, reason, true, false);
        }

        /**
         * @return a line that may run only once the person at the terminal has said yes to it, as a
         *         push that can discard commits on the remote, or a program on the
         *         {@link DangerousCommands} list, may
         */
        public static CommandScreening forThePerson(String reason) {
            return new CommandScreening(false, reason, true, true);
        }
    }

    /**
     * Screens a shell command line, and says why when it will not do.
     *
     * <p>The line is taken apart by {@link ShellCommandLine} and every command it names is screened
     * in turn -- the ones an operator separates, the ones a substitution nests, and the one a
     * {@code sh -c} string carries. Each is put through the {@link DangerousCommands} list
     * (applied to the BASENAME, and through prefix runners such as {@code env}/{@code xargs}, so
     * {@code /bin/rm} and {@code env rm} are held just like {@code rm}), the
     * {@link ProtectedLocations} check on absolute-path arguments and redirection targets, the
     * credential denylist, and the sandbox allowlist. What those find is put to the person; only
     * the sandbox allowlist refuses outright.</p>
     *
     * <p>What it deliberately does not do is refuse a line for containing a character. A pipe, a
     * redirection, a glob and a {@code $} inside an {@code awk} script are how ordinary shell work
     * is written; refusing them would refuse the work while stopping nothing, because the programs
     * a line runs are what matter, and those are read directly.</p>
     *
     * <p>This is defence-in-depth against a mistaken command, not an escape-proof boundary -- see
     * the class javadoc. Ordinary work must keep working, so nothing is refused on suspicion alone:
     * what cannot be read is reported as {@link CommandScreening#unclear} for someone else to
     * settle.</p>
     *
     * @param command the command line to screen
     * @return the verdict, with its reason
     */
    public CommandScreening screenCommand(String command) {
        return commandLineScreen.screen(command);
    }

    /**
     * Checks if a path is within the project directory
     *
     * @param filePath The file path to check
     * @return true if within project, false otherwise
     */
    public boolean isWithinProject(String filePath) {
        String canonical = getCanonicalPath(filePath);
        if (canonical == null) {
            return false;
        }
        // Compared as paths, not as text: a String prefix test admits a sibling directory whose
        // name merely begins with the project's own ("/w/project" would contain "/w/project-old"),
        // because it never requires a separator after the root.
        return Paths.get(canonical).normalize().startsWith(projectRoot);
    }

    /**
     * Gets the resolved canonical path
     *
     * @param filePath The file path to resolve
     * @return The canonical path or null if invalid
     */
    public String getCanonicalPath(String filePath) {
        if (filePath == null) {
            return null;
        }
        try {
            Path path = Paths.get(filePath);
            if (path.isAbsolute()) {
                return path.toAbsolutePath().normalize().toString();
            } else {
                return projectRoot.resolve(path).normalize().toString();
            }
        } catch (InvalidPathException | SecurityException unresolvable) {
            return null;
        }
    }

    /**
     * Whether sandbox mode lets this program run.
     *
     * @param security    the security settings in force
     * @param baseCommand the program name, already reduced to its first token
     * @return whether it is on the list the user set, or on the shipped one when they set none
     */
    static boolean sandboxAllows(SecurityConfig security, String baseCommand) {
        String[] configured = security == null ? null : security.getAllowedCommands();
        if (configured == null || configured.length == 0) {
            return DEFAULT_SANDBOX_COMMANDS.contains(baseCommand);
        }
        for (String allowed : configured) {
            if (allowed != null && allowed.trim().equalsIgnoreCase(baseCommand)) {
                return true;
            }
        }
        return false;
    }
}
