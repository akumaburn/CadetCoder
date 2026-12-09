package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.testing.TestServices;
import com.eonmux.cadetcoder.security.SecurityValidator;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code read} shows which variables a dotenv file sets, and never what they are set to.
 *
 * <p>A model that writes a script reading {@code .env} needs the variable names. The values are
 * the credentials, and what the model reads goes to the provider, the transcript and the session
 * log, so no value may appear in what {@code read} prints.</p>
 */
public class AdotenvFileIsReadWithItsValuesHiddenTest {

    private static final String SECRET = "hunter2-very-secret";

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    private TestOutputCapture output;
    private String            originalUserDir;
    private String            originalInteractive;
    private TestServices      services;

    @Before
    public void setUp() {
        originalUserDir     = System.getProperty("user.dir");
        originalInteractive = System.getProperty("cadet.interactive");
        System.setProperty("user.dir", tempFolder.getRoot().getAbsolutePath());
        System.setProperty("cadet.interactive", "false");
        services = TestServices.create();
        output   = new TestOutputCapture();
    }

    @After
    public void tearDown() {
        output.restore();
        System.setProperty("user.dir", originalUserDir);
        if (originalInteractive == null) {
            System.clearProperty("cadet.interactive");
        } else {
            System.setProperty("cadet.interactive", originalInteractive);
        }
    }

    private Path write(String name, String content) throws Exception {
        Path path = tempFolder.getRoot().toPath().resolve(name);
        Files.writeString(path, content);
        return path;
    }

    private static String envFile() {
        return String.join("\n",
                "# database for the local stack",
                "DB_HOST=localhost",
                "DB_PASSWORD=\"" + SECRET + "\"",
                "export API_TOKEN=" + SECRET,
                "EMPTY=",
                "# OLD_PASSWORD=" + SECRET,
                "MULTI=\"first",
                SECRET + "\"",
                "");
    }

    @Test
    public void theNamesAreShownAndNoValueIs() throws Exception {
        write(".env", envFile());

        int exit = services.command(ReadCommand.class).execute(new String[] {".env"});

        String shown = output.getAllOutput();
        assertThat(exit).isZero();
        assertThat(shown).contains("DB_HOST=<hidden, 9 characters>")
                         .contains("DB_PASSWORD=<hidden, 19 characters>")
                         .contains("export API_TOKEN=<hidden, 19 characters>")
                         .contains("EMPTY=")
                         .contains("# OLD_PASSWORD=<hidden, 19 characters>")
                         .contains("# <comment hidden>")
                         .contains("<line hidden>")
                         .contains("every value is hidden")
                         .doesNotContain(SECRET)
                         .doesNotContain("localhost")
                         .doesNotContain("local stack");
    }

    @Test
    public void multireadShowsItMaskedToo() throws Exception {
        write(".env.local", envFile());
        write("a.txt", "AAA\n");

        int exit = services.command(MultiReadCommand.class).execute(new String[] {"a.txt", ".env.local"});

        assertThat(exit).isZero();
        assertThat(output.getAllOutput()).contains("AAA")
                                         .contains("DB_PASSWORD=<hidden, 19 characters>")
                                         .doesNotContain(SECRET);
    }

    @Test
    public void aLinkNamedEnvThatPointsAtAkeyIsRefused() throws Exception {
        Path key = write("id_rsa", "-----BEGIN OPENSSH PRIVATE KEY-----\n" + SECRET + "\n");
        Path link = tempFolder.getRoot().toPath().resolve(".env");
        try {
            Files.createSymbolicLink(link, key);
        } catch (UnsupportedOperationException | java.io.IOException noLinks) {
            Assume.assumeNoException(noLinks);
        }

        services.command(ReadCommand.class).execute(new String[] {".env"});

        assertThat(output.getAllOutput()).doesNotContain(SECRET).doesNotContain("<hidden");
    }

    @Test
    public void onlyReadingIsLetThrough() throws Exception {
        write(".env", envFile());
        SecurityValidator validator = services.services().safeguards().rules();

        assertThat(validator.whyReadIsRefused(".env")).isNull();
        assertThat(validator.whyFileIsRefused(".env")).contains("credential file");
        assertThat(validator.isFileAccessAllowed(".env")).isFalse();
    }

    @Test
    public void anotherCredentialFileIsNotShownAtAll() throws Exception {
        write("id_rsa", SECRET + "\n");

        assertThat(services.services().safeguards().rules().isReadMasked("id_rsa")).isFalse();
        services.command(ReadCommand.class).execute(new String[] {"id_rsa"});

        assertThat(output.getAllOutput()).doesNotContain(SECRET);
    }

    @Test
    public void aModelsReadOfEnvIsNotRefusedBeforeItRuns() throws Exception {
        write(".env", envFile());
        assertThat(questions().whyPathIsRefused("read", ".env")).isNull();
        assertThat(questions().whyPathIsRefused("multiread", ".env")).isNull();
        assertThat(questions().whyPathIsRefused("write", ".env")).contains("credential file");
        assertThat(questions().whyPathIsRefused("edit", ".env")).contains("credential file");
    }

    private FileQuestion questions() {
        return new FileQuestion(services.services().safeguards());
    }
}
