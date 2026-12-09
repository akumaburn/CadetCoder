package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.CompletionService;
import com.eonmux.cadetcoder.ai.providers.ProviderConnector;
import com.eonmux.cadetcoder.auth.CredentialResolver;
import com.eonmux.cadetcoder.auth.GitHubCopilotAuth;
import com.eonmux.cadetcoder.config.AiConfig;
import com.eonmux.cadetcoder.net.AuthScheme;
import com.eonmux.cadetcoder.net.AwsSigV4Signer;
import com.eonmux.cadetcoder.ui.OutputFormatter;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Whether a connector has a credential, described without ever showing it, and the removal of
 * the GitHub Copilot one.
 *
 * <p>Stateless; safe for use from any thread. Nothing here returns secret material.</p>
 */
final class ConnectorCredentials {

    /**
     * The AWS variables a Signature V4 connector is authenticated with, beyond its own key.
     *
     * <p>They are kept out of the connector's {@code env} list on purpose. That list is read as a
     * set of alternatives -- any one populated variable is a credential -- and half of a SigV4
     * credential signs nothing, so listing the pair there would report a connector as configured
     * when it could not make a single request.</p>
     */
    private static final List<String> SIGV4_ENV =
            List.of("AWS_ACCESS_KEY_ID", "AWS_SECRET_ACCESS_KEY");

    /**
     * Minimum key length before any characters are revealed. Below this, the key is fully
     * masked so the visible prefix/suffix can never expose a large fraction of a short secret
     * (a 9-12 char key would otherwise reveal 8 of its characters).
     */
    private static final int MASK_REVEAL_THRESHOLD = 16;

    private ConnectorCredentials() {
    }

    /**
     * A human-readable, secret-free credential status for a connector.
     *
     * @param c       the connector
     * @param ai      the AI configuration holding saved keys
     * @param baseDir the base directory, which holds a Copilot login
     * @return the status phrase
     */
    static String credentialStatus(ProviderConnector c, AiConfig ai, Path baseDir) {
        if (ConnectorSupport.COPILOT_ID.equals(c.getId())) {
            return GitHubCopilotAuth.hasStoredLogin(baseDir)
                    ? "authenticated (device flow)" : "not logged in";
        }
        if (c.getAuthScheme() == AuthScheme.NONE) {
            return "no key required";
        }
        if (savedKey(c, ai) != null) {
            return "configured (saved key)";
        }
        for (String name : c.getEnv()) {
            String v = System.getenv(name);
            if (v != null && !v.isBlank()) {
                return "configured (env " + name + ")";
            }
        }
        if (hasSignatureCredentials(c)) {
            return "configured (env " + String.join(" + ", SIGV4_ENV) + ")";
        }
        return "no credential";
    }

    /**
     * Whether a usable credential can be resolved for the connector (saved, env, or Copilot login).
     *
     * @param c       the connector
     * @param ai      the AI configuration holding saved keys
     * @param baseDir the base directory, which holds a Copilot login
     * @return whether a request could be authenticated
     */
    static boolean hasCredential(ProviderConnector c, AiConfig ai, Path baseDir) {
        if (ConnectorSupport.COPILOT_ID.equals(c.getId())) {
            return GitHubCopilotAuth.hasStoredLogin(baseDir);
        }
        if (c.getAuthScheme() == AuthScheme.NONE) {
            return true;
        }
        if (savedKey(c, ai) != null) {
            return true;
        }
        return CredentialResolver.firstEnv(c.getEnv()) != null || hasSignatureCredentials(c);
    }

    /**
     * Whether a Signature V4 connector can sign with what is in the environment.
     *
     * <p>Asked through {@link AwsSigV4Signer.Credentials#fromEnvironment()} because that is already
     * the definition of "AWS credentials are present" -- it is what {@code createBackend} calls to
     * build the backend, and it requires the access key and the secret together. Answering the
     * question anywhere else would let the two definitions drift, which is how a working Bedrock
     * setup came to be listed as having no credential: the connector declares one variable,
     * {@code AWS_BEARER_TOKEN_BEDROCK}, and this was the only list consulted.</p>
     */
    private static boolean hasSignatureCredentials(ProviderConnector c) {
        return c.getAuthScheme() == AuthScheme.AWS_SIGV4
               && AwsSigV4Signer.Credentials.fromEnvironment() != null;
    }

    /**
     * Every environment variable that authenticates a connector, for listing to the user.
     *
     * <p>Display only. {@link #hasCredential} must not be derived from this, for the reason
     * {@link #SIGV4_ENV} records.</p>
     *
     * @param c the connector
     * @return the variable names
     */
    static List<String> credentialEnv(ProviderConnector c) {
        if (c.getAuthScheme() != AuthScheme.AWS_SIGV4) {
            return c.getEnv();
        }
        List<String> names = new ArrayList<>(c.getEnv());
        names.addAll(SIGV4_ENV);
        return names;
    }

    /**
     * How to supply a connector's credential through the environment, phrased for a person.
     *
     * <p>Not a plain join of {@link #credentialEnv}: the SigV4 variables are needed together while
     * the rest are alternatives, and "export A or B or C" would be an instruction that does not
     * work. Empty when the connector reads no environment variable at all.</p>
     *
     * @param c the connector
     * @return the hint, possibly empty
     */
    static String environmentHint(ProviderConnector c) {
        List<String> alternatives = new ArrayList<>(c.getEnv());
        if (c.getAuthScheme() == AuthScheme.AWS_SIGV4) {
            alternatives.add(String.join(" together with ", SIGV4_ENV));
        }
        return String.join(" or ", alternatives);
    }

    private static String savedKey(ProviderConnector c, AiConfig ai) {
        if (ai == null || ai.getProviderApiKeys() == null) {
            return null;
        }
        String k = ai.getProviderApiKeys().get(c.getId());
        return (k != null && !k.isBlank()) ? k : null;
    }

    /**
     * Masks an API key for display, revealing only a short prefix/suffix.
     *
     * @param key the key, possibly {@code null}
     * @return the masked form
     */
    static String maskKey(String key) {
        if (key == null || key.isBlank()) {
            return "(none)";
        }
        String k = key.trim();
        if (k.length() < MASK_REVEAL_THRESHOLD) {
            return "****";
        }
        return k.substring(0, 4) + "..." + k.substring(k.length() - 4);
    }

    /**
     * Disconnects GitHub Copilot, whichever command was asked to do it.
     *
     * <p>{@code login logout github-copilot} and {@code copilot logout} are the same act, and a
     * token removed by one of them has to be removed by the other. Written twice, the second copy is
     * the one that eventually stops calling {@link CompletionService#resetActiveClient()} and leaves a
     * process authenticating with a credential the user has been told is gone.</p>
     *
     * @param baseDir     the base directory, which holds the login
     * @param completions told to choose its client again, so no request goes out on the login
     * @return the exit code: 0 whether or not there was anything stored, 1 when a stored token could
     *         not be removed
     */
    static int logOutOfCopilot(Path baseDir, CompletionService completions) {
        boolean removed;
        try {
            removed = GitHubCopilotAuth.clearStoredLogin(baseDir);
        } catch (IOException failure) {
            // Distinguished from "nothing stored" on purpose: the token is still on disk and still
            // authenticates this machine, so reporting a clean logout would leave the user believing
            // a live credential had been revoked.
            OutputFormatter.printError("Could not remove the stored GitHub Copilot credentials: "
                                       + failure.getMessage() + " - this machine is still logged in.");
            return 1;
        }
        OutputFormatter.printInfo(removed ? "Removed stored GitHub Copilot credentials."
                                          : "No stored GitHub Copilot credentials to remove.");
        completions.resetActiveClient();
        return 0;
    }
}
