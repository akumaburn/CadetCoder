package com.eonmux.cadetcoder.security;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What each interpreter accepts before its script.
 */
class ScriptInterpreterTest {

    @Test
    void aProgramThatIsNoInterpreterHasNone() {
        assertThat(ScriptInterpreter.named("ls")).isNull();
    }

    @Test
    void aShellRunsAFileOfAnyName() {
        ScriptInterpreter bash = ScriptInterpreter.named("bash");

        assertThat(bash.isShell()).isTrue();
        assertThat(bash.runsScriptNamed("build")).isTrue();
    }

    @Test
    void anInterpreterRunsOnlyItsOwnScripts() {
        ScriptInterpreter python = ScriptInterpreter.named("Python3.12");

        assertThat(python.isShell()).isFalse();
        assertThat(python.runsScriptNamed("tool.py")).isTrue();
        assertThat(python.runsScriptNamed("tool.rb")).isFalse();
    }

    @Test
    void theScriptFollowsTheOptionsOnTheList() {
        ScriptInterpreter python = ScriptInterpreter.named("python3");

        assertThat(python.scriptIndex(List.of("python3", "-u", "tool.py"))).isEqualTo(2);
        assertThat(python.scriptIndex(List.of("python3", "-c", "print(1)"))).isEqualTo(-1);
        assertThat(python.scriptIndex(List.of("python3", "-u"))).isEqualTo(-1);
    }

    @Test
    void aShellsDashOTakesOnlyTheValuesOnItsList() {
        ScriptInterpreter bash = ScriptInterpreter.named("bash");

        assertThat(bash.scriptIndex(List.of("bash", "-euo", "pipefail", "x.sh"))).isEqualTo(3);
        assertThat(bash.scriptIndex(List.of("bash", "-o", "posix", "x.sh"))).isEqualTo(-1);
        assertThat(bash.scriptIndex(List.of("bash", "-l", "x.sh"))).isEqualTo(-1);
    }
}
