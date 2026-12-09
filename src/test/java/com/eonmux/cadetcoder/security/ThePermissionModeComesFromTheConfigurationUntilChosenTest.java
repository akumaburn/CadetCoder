package com.eonmux.cadetcoder.security;

import com.eonmux.cadetcoder.config.ConfigOverrides;
import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.config.PermissionMode;
import com.eonmux.cadetcoder.config.SecurityConfig;
import org.junit.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Where a session's permission mode comes from, and the names a mode is written with.
 */
public class ThePermissionModeComesFromTheConfigurationUntilChosenTest {

    /** Modes over settings that answer exactly as given, a missing approval included. */
    private static PermissionModes modesWith(String approval, boolean readOnly) {
        SecurityConfig security = mock(SecurityConfig.class);
        when(security.getCommandApproval()).thenReturn(approval);
        when(security.isReadOnlyMode()).thenReturn(readOnly);
        return new PermissionModes(security);
    }

    private static PermissionMode currentWith(String approval, boolean readOnly) {
        return modesWith(approval, readOnly).current();
    }

    @Test
    public void theConfiguredApprovalIsTheMode() {
        assertThat(currentWith("auto", false)).isEqualTo(PermissionMode.AUTO);
        assertThat(currentWith("allow", false)).isEqualTo(PermissionMode.ALLOW);
        assertThat(currentWith("ask", false)).isEqualTo(PermissionMode.ASK);
        assertThat(currentWith("manual", false)).isEqualTo(PermissionMode.ASK);
    }

    @Test
    public void readOnlyModeOutranksTheConfiguredApproval() {
        assertThat(currentWith("allow", true)).isEqualTo(PermissionMode.READ_ONLY);
    }

    @Test
    public void aSettingThatNamesNoModeLetsNothingThroughOnItsOwn() {
        assertThat(currentWith(null, false)).isEqualTo(PermissionMode.ASK);
        assertThat(currentWith("everything", false)).isEqualTo(PermissionMode.ASK);
    }

    @Test
    public void aChoiceOutranksTheConfiguration() {
        PermissionModes modes = modesWith("allow", true);
        modes.choose(PermissionMode.ASK);

        assertThat(modes.current()).isEqualTo(PermissionMode.ASK);
    }

    @Test
    public void theDefaultIsAuto() {
        assertThat(new SecurityConfig().getCommandApproval()).isEqualTo("auto");
    }

    @Test
    public void theSettingTakesEveryApprovalModeButReadOnly() {
        Configuration config = new Configuration();
        for (String mode : new String[] {"ask", "auto", "allow", "manual"}) {
            ConfigOverrides.apply(config, "security.commandApproval", mode);
            assertThat(PermissionMode.parse(config.getSecurity().getCommandApproval()))
                    .as(mode).isPresent();
        }
        assertThatThrownBy(() -> ConfigOverrides.apply(config, "security.commandApproval",
                                                       "read-only"))
                .hasMessageContaining("security.readOnlyMode");
    }

    @Test
    public void everyNameIsRead() {
        assertThat(PermissionMode.parse("Read_Only")).contains(PermissionMode.READ_ONLY);
        assertThat(PermissionMode.parse("readonly")).contains(PermissionMode.READ_ONLY);
        assertThat(PermissionMode.parse(" ALLOW ")).contains(PermissionMode.ALLOW);
        assertThat(PermissionMode.parse("nope")).isEmpty();
        assertThat(PermissionMode.parse(null)).isEmpty();
    }
}
