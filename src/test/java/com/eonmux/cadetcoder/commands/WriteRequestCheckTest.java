package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.config.SecurityConfig;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.assertj.core.api.Assertions.assertThat;

public class WriteRequestCheckTest {

    private final CommandLog       log   = new CommandLog((step, detail) -> { },
                                                          (operation, message) -> { },
                                                          (operation, message) -> { });
    private final SecurityConfig security = new Configuration().getSecurity();
    private TestOutputCapture                  output;

    @Before
    public void setUp() {
        output = new TestOutputCapture();
    }

    @After
    public void tearDown() {
        output.stopCapture();
    }

    /** A check held to the content limit the settings name now. */
    private WriteRequestCheck check() {
        return new WriteRequestCheck(log, "write <file_path>", ContentLimit.configured(security));
    }

    @Test
    public void passesAnOrdinaryRequest() {
        assertThat(check().passes(new WriteRequest("notes.txt", "text", false, false))).isTrue();
    }

    @Test
    public void rejectsABlankPathWithTheUsage() {
        boolean passed = check().passes(new WriteRequest("  ", "text", false, false));

        assertThat(passed).isFalse();
        assertThat(output.getAllOutput()).contains("File path cannot be empty").contains("write <file_path>");
    }

    @Test
    public void rejectsAPathWithAWildcard() {
        boolean passed = check().passes(new WriteRequest("notes*.txt", "text", false, false));

        assertThat(passed).isFalse();
        assertThat(output.getAllOutput()).contains("File path contains invalid characters");
    }

    @Test
    public void acceptsTwoDotsInsideAFileName() {
        assertThat(check().passes(new WriteRequest("my..notes.txt", "text", false, false))).isTrue();
    }

    @Test
    public void warnsAboutAnAbsolutePathAndLetsItThrough() {
        boolean passed = check().passes(new WriteRequest("C:notes.txt", "text", false, false));

        assertThat(passed).isTrue();
        assertThat(output.getAllOutput()).contains("Using absolute path: C:notes.txt");
    }

    @Test
    public void letsMissingContentThroughAsAnEmptyFile() {
        boolean passed = check().passes(new WriteRequest("notes.txt", null, false, false));

        assertThat(passed).isTrue();
        assertThat(output.getAllOutput()).contains("Content is null, will write an empty file");
    }

    @Test
    public void rejectsContentOverTheLimitCountedInBytes() {
        security.setMaxFileContentSize(1);
        String content = "é".repeat(512 * 1024 + 1);

        boolean passed = check().passes(new WriteRequest("notes.txt", content, false, false));

        assertThat(passed).isFalse();
        assertThat(output.getAllOutput()).contains("Content size exceeds maximum limit (1MB)");
    }

    @Test
    public void doesNotMeasureContentThatIsTypedInLater() {
        security.setMaxFileContentSize(1);
        String content = "a".repeat(2 * 1024 * 1024);

        assertThat(check().passes(new WriteRequest("notes.txt", content, true, false))).isTrue();
    }
}
