package com.eonmux.cadetcoder.auth;

import com.eonmux.cadetcoder.testing.ManualTicker;
import com.eonmux.cadetcoder.testing.TestClock;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class GitHubCopilotAuthTest {

    /** A device code GitHub asks to be polled for every second, the shortest wait it can ask. */
    private static final String DEVICE_CODE = "{\"device_code\":\"DC123\",\"user_code\":\"ABCD-1234\","
            + "\"verification_uri\":\"https://github.com/login/device\","
            + "\"expires_in\":900,\"interval\":1}";

    @Rule
    public TemporaryFolder baseDir = new TemporaryFolder();

    private final ByteArrayOutputStream shown = new ByteArrayOutputStream();

    private CopilotDeviceLogin loginThrough(FakeGitHub gitHub, ManualTicker ticker) {
        GitHubCopilotAuth auth = new GitHubCopilotAuth(baseDir.getRoot().toPath(), TestClock.standing(),
                                                       gitHub);
        return new CopilotDeviceLogin(auth, gitHub, ticker);
    }

    private PrintStream screen() {
        return new PrintStream(shown, true, StandardCharsets.UTF_8);
    }

    private String shownText() {
        return shown.toString(StandardCharsets.UTF_8);
    }

    @Test
    public void parsesDeviceCodeResponse() throws Exception {
        String json = "{\"device_code\":\"DC123\",\"user_code\":\"ABCD-1234\","
                + "\"verification_uri\":\"https://github.com/login/device\","
                + "\"expires_in\":900,\"interval\":5}";
        CopilotDeviceLogin.DeviceCode dc = CopilotDeviceLogin.parseDeviceCode(json);
        assertThat(dc.deviceCode()).isEqualTo("DC123");
        assertThat(dc.userCode()).isEqualTo("ABCD-1234");
        assertThat(dc.verificationUri()).isEqualTo("https://github.com/login/device");
        assertThat(dc.interval()).isEqualTo(5);
        assertThat(dc.expiresIn()).isEqualTo(900);
    }

    @Test
    public void parsesCopilotTokenResponse() throws Exception {
        String json = "{\"token\":\"tid=abc;exp=123\",\"expires_at\":1893456000}";
        GitHubCopilotAuth.CopilotToken token = GitHubCopilotAuth.parseCopilotToken(json, 0L);
        assertThat(token.token()).isEqualTo("tid=abc;exp=123");
        assertThat(token.expiresAt()).isEqualTo(1893456000L);
    }

    /**
     * The login borrows the client ID GitHub issued to its own editor integrations, and GitHub has
     * not approved this tool. The person is told so before anything is sent to GitHub.
     */
    @Test
    public void theDisclaimerIsShownBeforeGitHubIsContacted() {
        FakeGitHub gitHub = new FakeGitHub(this::shownText)
                .answers(CopilotDeviceLogin.DEVICE_CODE_URL, 503, "");

        assertThatThrownBy(() -> loginThrough(gitHub, ManualTicker.standing()).login(screen()))
                .hasMessageContaining("status 503");

        assertThat(gitHub.shownAtEachRequest()).hasSize(1);
        assertThat(gitHub.shownAtEachRequest().get(0))
                .contains("not affiliated with or endorsed by GitHub")
                .contains("GitHub's terms")
                .contains("at your own risk");
    }

    /**
     * A token that cannot be stored makes the whole login worthless, and the person would only find
     * out after authorizing a device code in the browser.
     */
    @Test
    public void aLoginThatCouldNotBeStoredIsRefusedBeforeGitHubIsAsked() throws IOException {
        Files.createDirectories(baseDir.getRoot().toPath().resolve("copilot-auth.json"));
        FakeGitHub gitHub = new FakeGitHub();

        assertThatThrownBy(() -> loginThrough(gitHub, ManualTicker.standing()).login(screen()))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("something other than a file is there")
                .hasMessageContaining("Move or remove it");

        assertThat(gitHub.requests()).as("no device code was asked for").isEmpty();
        assertThat(shownText()).doesNotContain("enter the code");
    }

    @Test
    public void anAuthorizedDeviceIsStoredAndExchangedForACopilotToken() throws Exception {
        FakeGitHub gitHub = new FakeGitHub()
                .answers(CopilotDeviceLogin.DEVICE_CODE_URL, 200, DEVICE_CODE)
                .answers(CopilotDeviceLogin.ACCESS_TOKEN_URL, 200, "{\"access_token\":\"gho_example\"}")
                .answers(GitHubCopilotAuth.COPILOT_TOKEN_URL, 200,
                         "{\"token\":\"tid=abc\",\"expires_at\":1893456000}");

        GitHubCopilotAuth.CopilotToken token = loginThrough(gitHub, ManualTicker.standing()).login(screen());

        assertThat(token.token()).isEqualTo("tid=abc");
        assertThat(shownText()).contains("https://github.com/login/device").contains("ABCD-1234");
        Path root = baseDir.getRoot().toPath();
        assertThat(GitHubCopilotAuth.hasStoredLogin(root)).isTrue();
        HttpRequest exchange = gitHub.requests().get(2);
        assertThat(exchange.headers().firstValue("Authorization")).hasValue("token gho_example");
    }

    /**
     * The device code's life is measured on the ticker, so a clock set back while the person is in
     * the browser cannot keep the login polling a code GitHub has already let expire.
     */
    @Test
    public void aDeviceCodeThatOutlivesItsLifeEndsTheLogin() {
        FakeGitHub gitHub = new FakeGitHub()
                .answers(CopilotDeviceLogin.DEVICE_CODE_URL, 200, DEVICE_CODE)
                .answers(CopilotDeviceLogin.ACCESS_TOKEN_URL, 200, "{\"error\":\"authorization_pending\"}");

        assertThatThrownBy(() -> loginThrough(gitHub, ManualTicker.ticking(Duration.ofMinutes(10)))
                                     .login(screen()))
                .hasMessage("Copilot device authorization timed out");

        assertThat(gitHub.requests()).as("one code request, then one poll before fifteen minutes passed")
                                     .hasSize(2);
        assertThat(GitHubCopilotAuth.hasStoredLogin(baseDir.getRoot().toPath())).isFalse();
    }

    @Test
    public void aStoredLoginIsExchangedForATokenThroughGitHub() throws IOException {
        FakeGitHub gitHub = new FakeGitHub()
                .answers(GitHubCopilotAuth.COPILOT_TOKEN_URL, 200,
                         "{\"token\":\"tid=abc\",\"expires_at\":1893456000}");
        GitHubCopilotAuth auth = new GitHubCopilotAuth(baseDir.getRoot().toPath(), TestClock.standing(),
                                                       gitHub);
        auth.storeOAuthToken("gho_example");

        assertThat(auth.getValidCopilotToken().token()).isEqualTo("tid=abc");
        assertThat(auth.getValidCopilotToken().token())
                .as("a token good for years is not minted again")
                .isEqualTo("tid=abc");
        assertThat(gitHub.requests()).hasSize(1);
    }

    @Test
    public void anExchangeGitHubRefusesLeavesNoToken() throws IOException {
        FakeGitHub gitHub = new FakeGitHub().answers(GitHubCopilotAuth.COPILOT_TOKEN_URL, 401, "");
        GitHubCopilotAuth auth = new GitHubCopilotAuth(baseDir.getRoot().toPath(), TestClock.standing(),
                                                       gitHub);
        auth.storeOAuthToken("gho_revoked");

        assertThat(auth.getValidCopilotToken()).isNull();
    }
}
