package com.eonmux.cadetcoder.commands;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

public class WriteArgumentsTest {

    private final List<String> steps = new ArrayList<>();
    private final CommandLog   log   = new CommandLog((step, detail) -> steps.add(step + "|" + detail),
                                                      (operation, message) -> { },
                                                      (operation, message) -> { });

    @Test
    public void keepsTheContentTokenVerbatim() {
        WriteRequest request = WriteArguments.read(new String[] {"a.txt", "two  spaces\n"}, log).request().get();

        assertThat(request).isEqualTo(new WriteRequest("a.txt", "two  spaces\n", false, false));
    }

    @Test
    public void recognizesFlagsInAnyPosition() {
        WriteRequest request = WriteArguments.read(new String[] {"-f", "a.txt", "x", "--interactive"}, log)
                                             .request().get();

        assertThat(request.force()).isTrue();
        assertThat(request.interactive()).isTrue();
        assertThat(request.content()).isEqualTo("x");
    }

    @Test
    public void joinsTokensAfterTheContentWithOneSpace() {
        WriteRequest request = WriteArguments.read(new String[] {"a.txt", "x", "y"}, log).request().get();

        assertThat(request.content()).isEqualTo("x y");
    }

    @Test
    public void takesADashedPathAfterTheEndOfOptions() {
        WriteRequest request = WriteArguments.read(new String[] {"--", "-notes.txt", "-f"}, log).request().get();

        assertThat(request.targetPath()).isEqualTo("-notes.txt");
        assertThat(request.content()).isEqualTo("-f");
        assertThat(request.force()).isFalse();
    }

    @Test
    public void takesADashedTokenAfterThePathAsContent() {
        WriteRequest request = WriteArguments.read(new String[] {"a.txt", "-x"}, log).request().get();

        assertThat(request.content()).isEqualTo("-x");
    }

    @Test
    public void reportsAnUnknownOptionInThePathPosition() {
        WriteArguments parsed = WriteArguments.read(new String[] {"-x", "a.txt"}, log);

        assertThat(parsed.unknownOption()).contains("-x");
        assertThat(parsed.request()).isEmpty();
    }

    @Test
    public void hasNoRequestWhenOnlyFlagsAreGiven() {
        WriteArguments parsed = WriteArguments.read(new String[] {"-i", "-f"}, log);

        assertThat(parsed.unknownOption()).isEmpty();
        assertThat(parsed.request()).isEmpty();
    }

    @Test
    public void logsFlagsAndThePathInTheOrderRead() {
        WriteArguments.read(new String[] {"-f", "a.txt", "-i"}, log);

        assertThat(steps).containsExactly("Setting mode|Force overwrite enabled",
                                          "Parsing arguments|File: a.txt",
                                          "Setting mode|Interactive input enabled");
    }
}
