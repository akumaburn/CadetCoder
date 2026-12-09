package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.providers.ProviderConnector;
import com.eonmux.cadetcoder.auth.CopilotSignIn;
import com.eonmux.cadetcoder.auth.GitHubCopilotAuth;
import com.eonmux.cadetcoder.config.AiConfig;
import com.eonmux.cadetcoder.net.AuthScheme;
import com.eonmux.cadetcoder.ui.CommandUsage;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.ui.UnifiedOutput;
import java.io.IOException;

import java.nio.file.Path;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Objects;

/**
 * Easy provider authentication ("login") for the interactive shell and the CLI.
 *
 * <pre>
 *   login                  interactive: pick a provider, then authenticate it
 *   login &lt;provider&gt;        authenticate a specific connector (prompts for an API key,
 *                          or runs the GitHub Copilot device flow)
 *   login status           show the auth status of every connector (keys are never shown)
 *   login logout &lt;prov&gt;     remove the saved API key (or Copilot token) for a provider
 * </pre>
 *
 * <p>API keys are <em>not</em> written to the command history and are stored per provider in
 * the configuration. The key is <em>not</em> shown as it is typed: in the shell it is read on the
 * input line, which draws one mark per character, and outside it with
 * {@link java.io.Console#readPassword(String, Object...)}. With neither, as when input is
 * redirected, the key is <em>never</em> read: the user is directed to export the provider
 * environment variable instead. After a successful login the user is offered the chance to make
 * the provider active and choose a model.</p>
 */
@picocli.CommandLine.Command (name = "login", description = "Connect an AI provider (API key or device flow)")
public final class LoginCommand implements CommandRegistry.Command {

    /**
     * The configuration credentials and the active model are written to, the connectors and their
     * models, and the service told to choose its client again.
     */
    private final ProviderSettings settings;

    /** The zone a token's expiry is written in for the person. */
    private final Clock clock;

    /** What a Copilot login is made with. */
    private final CopilotSignIn copilot;

    /**
     * @param settings the configuration credentials and the active model are written to, the
     *                 connectors and their models, and the service told to choose its client again
     * @param clock    the zone a token's expiry is written in for the person
     * @param copilot  what a Copilot login is made with
     */
    public LoginCommand(ProviderSettings settings, Clock clock, CopilotSignIn copilot) {
        this.settings = Objects.requireNonNull(settings, "settings");
        this.clock    = Objects.requireNonNull(clock, "clock");
        this.copilot  = Objects.requireNonNull(copilot, "copilot");
    }

    /** @return the base directory, which holds a Copilot login */
    private Path baseDir() {
        return settings.baseDir();
    }

    @Override
    public int execute(String[] args) {
        String action = (args.length > 0 && args[0] != null)
                ? args[0].trim().toLowerCase(Locale.ROOT) : "";
        Integer refused = refusalOf(action);
        if (refused != null) {
            return refused;
        }
        switch (action) {
            case "":
                return interactiveLogin();
            case "status":
            case "list":
                return status();
            case "logout":
            case "signout":
                return logout(args.length > 1 ? args[1] : null);
            default:
                return loginProvider(action, args);
        }
    }

    /**
     * Refuses any action but a read when the model, not the user, asked for it.
     *
     * @param action the action, lower-cased
     * @return the exit code of a refusal, or {@code null} when the action may go ahead
     */
    private static Integer refusalOf(String action) {
        if (action.equals("status") || action.equals("list")) {
            return null;
        }
        return ModelDispatch.refuseSetupChange(("login " + action).trim());
    }

    private int interactiveLogin() {
        ProviderConnector c = new ProviderChoice(settings.support(), baseDir())
                .promptForProvider("Login - choose a provider");
        if (c == null) {
            OutputFormatter.printInfo("Login cancelled.");
            return 0;
        }
        return authenticate(c);
    }

    private int loginProvider(String providerId, String[] args) {
        if (args.length > 1) {
            OutputFormatter.printWarning("Extra arguments ignored. For security, the API key is "
                    + "requested at a prompt (it is never read from the command line or history).");
        }
        ProviderConnector c = settings.support().connector(providerId);
        if (c == null) {
            OutputFormatter.printError("Unknown provider: " + providerId);
            OutputFormatter.printInfo("Run '" + CommandUsage.prefix() + "login' with no arguments to choose from the list, "
                    + "or '" + CommandUsage.prefix() + "models providers' to see every connector.");
            return 1;
        }
        return authenticate(c);
    }

    private int authenticate(ProviderConnector c) {
        if (ConnectorSupport.COPILOT_ID.equals(c.getId())) {
            return copilotLogin(c);
        }
        if (c.getAuthScheme() == AuthScheme.NONE) {
            OutputFormatter.printSuccess(c.getDisplayName() + " needs no API key.");
            return new ProviderActivation(settings).offer(c);
        }
        switch (new ApiKeyCredential(settings.config(), settings.completions()).askAndSave(c)) {
            case SAVED:
                return new ProviderActivation(settings).offer(c);
            case CANCELLED:
                return 0;
            default:
                return 1;
        }
    }

    /**
     * Renders a token expiry for a person to read.
     *
     * <p>The raw {@code expiresAt} is a Unix epoch second count. Printed as-is it told the user
     * nothing they could act on.</p>
     *
     * @param epochSeconds the expiry, in seconds since the epoch
     * @return a date-time in the clock's zone, or the raw value if it cannot be interpreted
     */
    private String formatExpiry(long epochSeconds) {
        try {
            return Instant.ofEpochSecond(epochSeconds).atZone(clock.getZone())
                          .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
        } catch (DateTimeException e) {
            return String.valueOf(epochSeconds);
        }
    }

    private int copilotLogin(ProviderConnector c) {
        OutputFormatter.printHeader("GitHub Copilot login");
        try {
            GitHubCopilotAuth.CopilotToken token = copilot.under(baseDir()).login(System.out);
            OutputFormatter.printSuccess("GitHub Copilot connected (token valid until "
                    + formatExpiry(token.expiresAt()) + ").");
            settings.completions().resetActiveClient();
            return new ProviderActivation(settings).offer(c);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            OutputFormatter.printError("Copilot login failed: " + e.getMessage());
            return 1;
        } catch (IOException | IllegalStateException e) {
            OutputFormatter.printError("Copilot login failed: " + e.getMessage());
            return 1;
        }
    }

    private int status() {
        AiConfig ai = settings.ai();
        String active = ai.getProvider();
        OutputFormatter.printHeader("Provider login status");
        boolean anyActive = false;
        for (ProviderConnector c : settings.support().connectors()) {
            boolean isActive = c.getId().equals(active);
            anyActive |= isActive;
            UnifiedOutput.printf("  %s %-22s %-26s %s%n",
                    isActive ? "*" : " ", c.getId(), c.getDisplayName(),
                    ConnectorCredentials.credentialStatus(c, ai, baseDir()));
        }
        String prefix = CommandUsage.prefix();
        // The legend is for a marker that is only on the list when a provider is active. Printed
        // unconditionally, it explained a '*' that appeared nowhere -- on a first run, which is
        // exactly when someone reads this, no provider is set.
        if (anyActive) {
            OutputFormatter.printInfo("'*' marks the active provider.");
        } else {
            OutputFormatter.printInfo("No provider is active yet.");
        }
        OutputFormatter.printInfo("Run '" + prefix + "login <provider>' to authenticate, or '"
                + prefix + "models use <provider> <model>' to switch models.");
        return 0;
    }

    private int logout(String providerId) {
        if (providerId == null || providerId.isBlank()) {
            OutputFormatter.printError("Which provider should I log out of?");
            OutputFormatter.printInfo("Usage: " + CommandUsage.prefix()
                    + "login logout <provider>");
            return 1;
        }
        String id = providerId.trim().toLowerCase(Locale.ROOT);
        if (ConnectorSupport.COPILOT_ID.equals(id)) {
            return ConnectorCredentials.logOutOfCopilot(baseDir(), settings.completions());
        }
        return new ApiKeyCredential(settings.config(), settings.completions()).remove(id);
    }

    @Override
    public String getUsage() {
        return "login [<provider> | status | logout <provider>]";
    }
}
