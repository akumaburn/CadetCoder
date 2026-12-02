package com.eonmux.cadetcoder.test;

import com.eonmux.cadetcoder.config.ConfigManager;
import com.eonmux.cadetcoder.config.Configuration;

/**
 * Sandbox mode, on for as long as a test holds it, with the programs the test names allowed.
 *
 * <p>A program sandbox mode does not list is the one shell line the screen still refuses outright:
 * everything else it objects to is put to the person. A test about how a refusal reaches the model
 * needs a line that is refused, so it turns sandbox mode on with this. {@link #close()} puts the
 * configuration back.</p>
 */
public final class SandboxedShell implements AutoCloseable {

    private final Configuration.SecurityConfig security;
    private final boolean                      sandboxMode;
    private final String[]                     allowedCommands;

    private SandboxedShell(Configuration.SecurityConfig security) {
        this.security        = security;
        this.sandboxMode     = security.isSandboxMode();
        this.allowedCommands = security.getAllowedCommands();
    }

    /**
     * @param programs the programs sandbox mode lets run
     * @return the sandbox, to close when the test ends
     */
    public static SandboxedShell allowing(String... programs) {
        Configuration.SecurityConfig security = ConfigManager.getInstance().getConfig().getSecurity();
        SandboxedShell               shell    = new SandboxedShell(security);
        security.setSandboxMode(true);
        security.setAllowedCommands(programs);
        return shell;
    }

    @Override
    public void close() {
        security.setSandboxMode(sandboxMode);
        security.setAllowedCommands(allowedCommands);
    }
}
