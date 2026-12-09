package com.eonmux.cadetcoder.config;

import com.eonmux.cadetcoder.util.OwnerOnlyFile;
import com.fasterxml.jackson.core.JsonPointer;
import com.fasterxml.jackson.databind.JsonNode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * The configuration of one run: where {@code config.json} is, what it says, and saving it back.
 *
 * <p>Opened once, by whoever starts the program, on the file the run reads and writes. Which file
 * that is never changes afterwards, nor does the {@link Configuration} handed out: a section given
 * to a collaborator stays the one in force for the whole run.</p>
 *
 * <p>{@link #saveChoice} and {@link #applyForThisRunOnly} are synchronized. Saving and the
 * {@link Configuration} handed out are not, so a caller that changes settings from more than one
 * thread must synchronise externally.</p>
 */
public final class ConfigStore {

    /**
     * Problems found while the file was being opened, reported once it is open.
     *
     * <p>Opening is quiet, because "Configuration loaded from ..." on every invocation is noise.
     * Two failures must not be quiet: a {@code config.json} that will not parse reverts the user's
     * entire configuration to defaults, and a file holding {@code ai.apiKey} that could not be made
     * owner-only stays readable by every local account. Both happen only while opening, so they are
     * held here and printed once it is over.</p>
     *
     * <p>How loudly each is told is carried with it, so a file that loaded with one key too many
     * does not read as a file that did not load at all.</p>
     */
    private final List<Deferred> deferredProblems = new ArrayList<>();

    /** Something to tell the user, and whether it stopped anything working. */
    private record Deferred(String message, boolean fatal) {
        void tell(Notices notices) {
            if (fatal) {
                notices.error(message);
            } else {
                notices.warning(message);
            }
        }
    }

    private final Path      configPath;
    private final CadetHome home;
    /** The file {@code --config} named, or {@code null} when the run uses the default one. */
    private final Path      namedFile;
    /** How the user is told what was done and what went wrong. */
    private final Notices        notices;
    /** Told when the configuration is read and when the command line changes it. */
    private final ConfigListener listener;
    /** Whether the file is being opened, during which routine housekeeping is not told. */
    private       boolean   opening;
    private       Configuration config;

    /** What the command line changed, which {@link #saveConfig()} leaves out of the file. */
    private volatile RunOnlySettings runOnly = RunOnlySettings.NONE;

    /** Builds a store that knows where its file is and holds the defaults until it is read. */
    private ConfigStore(CadetHome home, Path namedFile, Notices notices, ConfigListener listener) {
        this.configPath = namedFile != null ? namedFile : home.configFile();
        this.home       = home;
        this.namedFile  = namedFile;
        this.notices    = Objects.requireNonNull(notices, "notices");
        this.listener   = Objects.requireNonNull(listener, "listener");
        this.config     = new Configuration(home);
    }

    /**
     * Opens the configuration in its default place, {@code config.json} in {@code home}, creating
     * it with the defaults when it is not there yet.
     *
     * @param home     where global files live unless the configuration says otherwise
     * @param notices  how the user is told what was done and what went wrong
     * @param listener told when the configuration is read and when the command line changes it
     * @return the open store
     */
    public static ConfigStore open(CadetHome home, Notices notices, ConfigListener listener) {
        return opened(new ConfigStore(home, null, notices, listener));
    }

    /**
     * Opens the configuration in its default place, with nothing listening; see
     * {@link #open(CadetHome, Notices, ConfigListener)}.
     *
     * @param home    where global files live unless the configuration says otherwise
     * @param notices how the user is told what was done and what went wrong
     * @return the open store
     */
    public static ConfigStore open(CadetHome home, Notices notices) {
        return open(home, notices, ConfigListener.NONE);
    }

    /**
     * Opens the file {@code --config} named, and writes every change back to that file.
     *
     * <h2>Why reading and writing go together</h2>
     *
     * <p>Reading from the named file while saving to the default one would be worse than not
     * honouring the option at all: {@code config} would report the change as saved, and it would
     * land in a file the run is not reading. The default file is not touched, so naming a second
     * configuration never creates the first on a machine that has never had one.</p>
     *
     * @param file     where the configuration is; created with defaults when it is not there yet
     * @param home     where global files live unless the configuration says otherwise
     * @param notices  how the user is told what was done and what went wrong
     * @param listener told when the configuration is read and when the command line changes it
     * @return the open store
     * @throws IllegalArgumentException when no file is named
     */
    public static ConfigStore openNamed(Path file, CadetHome home, Notices notices,
                                        ConfigListener listener) {
        if (file == null || file.toString().isBlank()) {
            throw new IllegalArgumentException("a configuration file has to be named");
        }
        return opened(new ConfigStore(home, file, notices, listener));
    }

    /**
     * Opens a named file, with nothing listening; see
     * {@link #openNamed(Path, CadetHome, Notices, ConfigListener)}.
     *
     * @param file    where the configuration is
     * @param home    where global files live unless the configuration says otherwise
     * @param notices how the user is told what was done and what went wrong
     * @return the open store
     */
    public static ConfigStore openNamed(Path file, CadetHome home, Notices notices) {
        return openNamed(file, home, notices, ConfigListener.NONE);
    }

    /**
     * Reads a new store's file quietly, then reports what went wrong while doing so.
     *
     * <p>The problems held back are told once the listener has put the configuration's console
     * settings in force, and they are told whether or not reading went on to fail: a warning
     * already found, such as a file left readable by other users, is still worth having when the
     * run then stops.</p>
     */
    private static ConfigStore opened(ConfigStore store) {
        store.opening = true;
        boolean read = false;
        try {
            store.readFrom(store.configPath);
            read = true;
        } finally {
            store.opening = false;
            if (!read) {
                tellDeferredProblems(store);
            }
        }
        store.listener.read(store.config);
        tellDeferredProblems(store);
        return store;
    }

    private static void tellDeferredProblems(ConfigStore store) {
        store.deferredProblems.forEach(problem -> problem.tell(store.notices));
        store.deferredProblems.clear();
    }

    /**
     * The file {@code --config} named, for the checks that protect it as they protect the default
     * one.
     *
     * @return the named file, or empty when the run uses the default one
     */
    public Optional<Path> namedConfigFile() {
        return Optional.ofNullable(namedFile);
    }

    /**
     * Where global files live unless the configuration says otherwise.
     *
     * @return the home this store was opened in
     */
    public CadetHome home() {
        return home;
    }

    /** Reports a failure now, or once opening has finished. */
    private void reportProblem(String message) {
        report(new Deferred(message, true));
    }

    /** Reports something worth knowing but not fatal, now or once opening has finished. */
    private void reportWarning(String message) {
        report(new Deferred(message, false));
    }

    private void report(Deferred problem) {
        if (opening) {
            deferredProblems.add(problem);
        } else {
            problem.tell(notices);
        }
    }

    /** How routine housekeeping is told: not at all while the file is being opened. */
    private Notices notices() {
        return opening ? Notices.SILENT : notices;
    }

    /** Reads the file, creating the directory that holds it first. */
    private void readFrom(Path file) {
        Path holding = file.getParent();
        if (holding != null && !Files.exists(holding)) {
            try {
                Files.createDirectories(holding);
            } catch (IOException e) {
                notices.error("Failed to create config directory: " + e.getMessage());
            }
        }
        loadDefaultConfig();
        ConfigDirectories.ensure(config, notices());
    }

    /** Reads the configuration file, or creates it with the defaults when it is not there. */
    private void loadDefaultConfig() {
        if (Files.exists(configPath)) {
            loadConfig();
            notices().success("Loaded default configuration from " + configPath);
            return;
        }
        config = new Configuration(home);
        // Announced only when the file is actually there. saveConfig() reports its own I/O
        // failure, and a line naming a file that does not exist would be repeated by every run.
        if (saveConfig()) {
            notices().success("Created new default configuration at " + configPath);
        }
    }

    /**
     * Reads the configuration file, keeping the defaults when it cannot be read.
     *
     * <p>A file that cannot be read is reported whatever the phase: every setting the user has ever
     * saved has just been replaced by a default, and staying quiet about it would leave them to find
     * out by watching the tool behave as though they had configured nothing.</p>
     */
    private void loadConfig() {
        // The secrets in an existing file are only protected if the file on disk is owner-only,
        // which a file written before permissions were enforced is not.
        restrictToOwnerOnly(configPath);
        try {
            adopt(configPath, ConfigFile.read(configPath, home));
        } catch (IOException e) {
            reportProblem("Failed to load configuration from " + configPath
                          + " - continuing with defaults, which means none of your saved settings "
                          + "are in effect. The file is not overwritten, so this repeats until it "
                          + "is fixed. Cause: " + e.getMessage());
            config = new Configuration(home);
            // A security list the file may narrow is unknown, not empty: see AllowedActions.
            config.getSecurity().markFileUnreadable();
        }
    }

    /** Takes a configuration that was read as the one in force, and says so. */
    private void adopt(Path path, ConfigFile.Loaded loaded) {
        config = loaded.config();
        loaded.warnings(path).forEach(this::reportWarning);
        notices().success("Configuration loaded from " + path);
    }

    /**
     * Persists the configuration to disk.
     *
     * @return {@code true} if the configuration was saved successfully, {@code false} if an
     *         I/O error prevented the save (the error is also reported via the output formatter
     *         unless the file is still being opened). Callers that surface a success message
     *         to the user should gate it on this result.
     */
    public boolean saveConfig() {
        try {
            if (!Files.exists(configPath.getParent())) {
                Files.createDirectories(configPath.getParent());
            }
            // Brought into existence owner-only rather than created and then narrowed, so there is
            // no moment at which the file holding the API keys exists at whatever the umask
            // allowed. Narrowed again after the write in case it replaced the file rather than
            // rewriting it in place.
            String unprotected = OwnerOnlyFile.createOwnerOnly(configPath);
            if (unprotected != null) {
                reportProblem("Failed to create " + configPath + " restricted to this account - it "
                              + "may contain API keys and be readable by other users: "
                              + unprotected);
            }
            ConfigFile.write(configPath, runOnly.withoutThem(ConfigFile.rendered(config)));
            restrictToOwnerOnly(configPath);
            notices().success("Configuration saved to " + configPath);
            return true;
        } catch (IOException e) {
            notices().error("Failed to save configuration: " + e.getMessage());
            return false;
        }
    }

    /**
     * Restricts a file that may contain secrets to owner-only access ({@code rw-------}) on POSIX
     * filesystems.
     *
     * <p>Filesystems without POSIX permissions are left alone, and a missing file is a no-op, since
     * there is nothing to protect yet (see {@link OwnerOnlyFile#restrict}). Any other failure is
     * reported rather than swallowed, because it means the secrets are still readable by other
     * local accounts.</p>
     *
     * @param path the file to restrict; ignored when it does not exist
     */
    private void restrictToOwnerOnly(Path path) {
        String failure = OwnerOnlyFile.restrict(path);
        if (failure != null) {
            reportProblem("Failed to restrict permissions on " + path
                          + " - it may contain API keys and remain readable by other users: "
                          + failure);
        }
    }

    /**
     * The settings in force. Changes made to them last for the run, and are written by
     * {@link #saveConfig()}.
     *
     * @return the live configuration, never {@code null}
     */
    public Configuration getConfig() {
        return config;
    }

    /**
     * Saves the configuration after the user chose the named settings in this run.
     *
     * <p>{@link #saveConfig()} keeps a setting out of the file while it holds the value a flag
     * gave it, and a choice of that same value looks no different. A command that sets a value the
     * user asked for names it here, so the choice is saved and stays saved.</p>
     *
     * @param settings the settings chosen, named as {@code config set} names them
     * @return whether the file was written
     */
    public synchronized boolean saveChoice(String... settings) {
        JsonNode          rendered = ConfigFile.rendered(config);
        List<JsonPointer> named    = new ArrayList<>();
        for (String setting : settings) {
            JsonPointer path = RunOnlySettings.pointerTo(rendered, setting);
            if (path != null) {
                named.add(path);
            }
        }
        runOnly = runOnly.except(named);
        return saveConfig();
    }

    /**
     * Applies settings that last for this run and are never written to the file.
     *
     * <h2>Why the command line needs this</h2>
     *
     * <p>{@link #saveConfig()} writes the configuration, so a flag written into it like any other
     * change would be saved by the first command of the run that saved anything: one run with
     * {@code --base-dir} pointing at a scratch folder would move the user's base directory there for
     * every session after it. What the flags change is taken as the difference between the
     * configuration before and after {@code apply}, and a save puts each such setting back to what
     * the file said -- unless the run has changed it again since, which is a choice the user made
     * and is saved.</p>
     *
     * @param apply writes the flags into {@link #getConfig()}
     */
    public synchronized void applyForThisRunOnly(Runnable apply) {
        JsonNode before = ConfigFile.rendered(config);
        apply.run();
        runOnly = runOnly.plus(RunOnlySettings.between(before, ConfigFile.rendered(config)));
    }

    /**
     * Applies settings given as {@code <section>.<property>} to their values.
     *
     * <p>The directory tree and the log file follow the new settings at once: {@code baseDir} and
     * the log file's location, size cap and rotation count are all settable here, and the user would
     * otherwise be told a setting was saved while nothing under the new base directory existed and
     * every later line kept going to the old log. Both are skipped while the file is still being
     * opened, since nothing has been told where the log is yet.</p>
     *
     * @param overrides the settings and their values, as {@link ConfigOverrides#apply} takes them
     * @throws IllegalArgumentException if a setting is unknown or a value does not fit it
     */
    public void overrideFromCommandLine(Map<String, String> overrides) {
        for (Map.Entry<String, String> entry : overrides.entrySet()) {
            ConfigOverrides.apply(config, entry.getKey(), entry.getValue());
        }
        if (!opening) {
            ConfigDirectories.ensure(config, notices());
            listener.changed(config);
        }
    }
}
