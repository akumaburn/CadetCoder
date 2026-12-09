package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.testing.TestServices;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.util.PosixClasses;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code [[:cntrl:]]} in a {@code grep} pattern means a control character, as it does in GNU grep.
 *
 * <h2>The defect</h2>
 *
 * <p>Java read {@code [[:cntrl:]]} as a class of the characters {@code [ : c n t r l}. A model
 * looking for a stray control character in a shell script was shown 390 of its 547 lines, stripped
 * carriage returns the file never held, and kept looking. The fault was an unclosed quote, which
 * a search that matched nothing would have left it free to find.</p>
 */
class AposixClassInAgrepPatternIsAclassTest {

    @TempDir
    Path folder;

    private String originalWorkingDir;

    private TestOutputCapture output;

    @BeforeEach
    void setUp() throws Exception {
        originalWorkingDir = System.getProperty("user.dir");
        System.setProperty("user.dir", folder.toAbsolutePath().toString());
        output = new TestOutputCapture();
        output.startCapture();
    }

    @AfterEach
    void tearDown() {
        System.setProperty("user.dir", originalWorkingDir);
        output.stopCapture();
    }

    private String grep(String pattern) {
        output.reset();
        TestServices.create().command(GrepCommand.class).execute(new String[] {pattern, "--path=" + folder});
        return output.getAllOutput();
    }

    @Test
    void aPlainScriptHasNoControlCharacter() throws Exception {
        Files.writeString(folder.resolve("reset.sh"),
                          "#!/bin/bash\n# controls the reset\necho \"start\"\n");

        assertThat(grep("[[:cntrl:]]")).doesNotContain("reset.sh").doesNotContain("Found");
    }

    @Test
    void aControlCharacterIsFound() throws Exception {
        Files.writeString(folder.resolve("reset.sh"), "clean line\nbell\u0007 here\n");

        assertThat(grep("[[:cntrl:]]")).contains("bell").doesNotContain("clean line");
    }

    @Test
    void aClassJoinsTheOtherMembersOfItsBracket() throws Exception {
        Files.writeString(folder.resolve("names.txt"), "abc\na-b\n");

        // A match is highlighted, so a line is recognised by its number.
        assertThat(grep("^[[:alpha:]-]+$")).contains("1: ").contains("2: ");
        assertThat(grep("[^[:alpha:]]")).contains("2: ").doesNotContain("1: ");
    }

    @Test
    void everyClassGrepNamesIsTranslated() {
        for (String name : new String[] {"alnum", "alpha", "blank", "cntrl", "digit", "graph",
                                          "lower", "print", "punct", "space", "upper", "xdigit"}) {
            assertThat(PosixClasses.inJavaForm("[[:" + name + ":]]"))
                    .as(name).startsWith("[\\p{").endsWith("}]");
        }
    }

    @Test
    void aNameOutsideAbracketOrNotAclassIsLeftAsWritten() {
        assertThat(PosixClasses.inJavaForm("[:space:]")).isEqualTo("[:space:]");
        assertThat(PosixClasses.inJavaForm("[[:word:]]")).isEqualTo("[[:word:]]");
        assertThat(PosixClasses.inJavaForm("\\[[:space:]]")).isEqualTo("\\[[:space:]]");
        assertThat(PosixClasses.inJavaForm("a[b]c[:space:]")).isEqualTo("a[b]c[:space:]");
    }

    @Test
    void gnuSyntaxFlagsAreAcceptedAndChangeNothing() throws Exception {
        Files.writeString(folder.resolve("pom.xml"), "<a>\n<b>\n");

        for (String flag : new String[] {"-P", "-E", "-nP", "--perl-regexp"}) {
            output.reset();
            int exit = TestServices.create().command(GrepCommand.class).execute(new String[] {flag, "<a>|<b>", "--path=" + folder});
            assertThat(exit).as(flag).isZero();
            assertThat(output.getAllOutput()).as(flag).contains("Found 2 matches");
        }
    }
}
