package com.eonmux.cadetcoder.git;

import com.eonmux.cadetcoder.config.GitConfig;
import com.eonmux.cadetcoder.config.SecurityConfig;
import com.eonmux.cadetcoder.security.PermissionModes;
import com.eonmux.cadetcoder.security.ReadOnlyGuard;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.testing.Await;
import com.eonmux.cadetcoder.testing.TestClock;
import com.eonmux.cadetcoder.ui.ConsoleNotices;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import org.mockito.*;

import java.io.IOException;
import java.nio.file.*;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

public class AutoCommitSchedulerTest {

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    /** Where a file is written before it is moved into the watched project in one step. */
    @Rule
    public TemporaryFolder outside = new TemporaryFolder();

    @Mock
    private GitIntegration mockGitIntegration;

    @Mock
    private WatchService mockWatchService;

    @Mock
    private WatchKey mockWatchKey;

    @Mock
    private WatchEvent<Path> mockWatchEvent;

    @Mock
    private GitConfig mockGitConfig;

    private final SecurityConfig    security = new SecurityConfig();
    private final ManualDelayedWork later    =
            new ManualDelayedWork(TestClock.at(Instant.parse("2026-03-01T09:00:00Z")));

    private AutoCommitScheduler scheduler;
    private TestOutputCapture   outputCapture;
    private AutoCloseable       mocks;

    @Before
    public void setUp() throws Exception {
        mocks         = MockitoAnnotations.openMocks(this);
        outputCapture = new TestOutputCapture();
        scheduler     = new AutoCommitScheduler(mockGitIntegration, mockGitConfig,
                                                new ReadOnlyGuard(new PermissionModes(security),
                                                                  new ConsoleNotices()),
                                                later);
    }

    /** Every commit message the scheduler committed under, oldest first. */
    private List<String> committed() throws Exception {
        ArgumentCaptor<String> messages = ArgumentCaptor.forClass(String.class);
        verify(mockGitIntegration, atLeast(0)).commitEverything(messages.capture());
        return messages.getAllValues();
    }

    /**
     * Puts a file into the watched project as one change. Writing it in place is two changes (made,
     * then written), and the second replaces the commit the first scheduled at a moment the test
     * cannot see; a finished file moved in by one rename is reported once.
     */
    private void arriveAsOneChange(Path target, String content) throws IOException {
        Path written = Files.writeString(outside.getRoot().toPath().resolve(target.getFileName()), content);
        Files.move(written, target, StandardCopyOption.ATOMIC_MOVE);
    }

    /** Commits under a message that names the moment of the commit. */
    private void messagesNamingTheMoment() {
        when(mockGitConfig.getCommitMessageTemplate()).thenReturn("Auto-commit: {date} {time}");
    }

    /** The watch reporting {@code count} changes to one file at once. */
    private WatchKey reporting(int count, WatchEvent.Kind<?> kind) {
        doReturn(kind).when(mockWatchEvent).kind();
        doReturn(Collections.nCopies(count, mockWatchEvent)).when(mockWatchKey).pollEvents();
        return mockWatchKey;
    }

    @After
    public void tearDown() throws Exception {
        outputCapture.restore();
        if (scheduler != null) {
            scheduler.stop();
        }
        if (mocks != null) {
            mocks.close();
        }
    }

    @Test
    public void testStart_RefusedInReadOnlyMode() throws Exception {
        security.setReadOnlyMode(true);
        when(mockGitConfig.isAutoCommitEnabled()).thenReturn(true);

        scheduler.start();

        assertThat(outputCapture.getAllOutput()).doesNotContain("Auto-commit scheduler started");
        assertThat(outputCapture.getAllOutput()).contains("read-only");
        verify(mockGitIntegration, never()).commit(anyString());
    }

    @Test
    public void testStart_WithInterval() throws Exception {
        when(mockGitConfig.isAutoCommitEnabled()).thenReturn(true);
        when(mockGitConfig.getCommitTrigger()).thenReturn("oninterval");
        when(mockGitConfig.getCommitMessageTemplate()).thenReturn("Auto-commit: {date}");
        when(mockGitConfig.getAutoCommitIntervalMinutes()).thenReturn(60);

        scheduler.start();

        assertThat(outputCapture.getOutput()).contains("Auto-commit scheduler started with interval");
    }

    @Test
    public void testStart_WithOnChange() throws Exception {
        when(mockGitConfig.isAutoCommitEnabled()).thenReturn(true);
        when(mockGitConfig.getCommitTrigger()).thenReturn("onchange");
        when(mockGitConfig.getCommitMessageTemplate()).thenReturn("Auto-commit: {date}");

        scheduler.start();

        assertThat(outputCapture.getOutput()).contains("Auto-commit scheduler started with 'onChange' trigger");
    }

    @Test
    public void testStart_Disabled() throws Exception {
        when(mockGitConfig.isAutoCommitEnabled()).thenReturn(false);

        scheduler.start();

        // Should not start anything
        assertThat(outputCapture.getOutput()).doesNotContain("Auto-commit scheduler started");
    }

    @Test
    public void stoppingCallsOffTheCommitsStillToComeAndSaysSo() throws Exception {
        when(mockGitConfig.isAutoCommitEnabled()).thenReturn(true);
        when(mockGitConfig.getCommitTrigger()).thenReturn("oninterval");
        when(mockGitConfig.getCommitMessageTemplate()).thenReturn("Auto-commit: {date}");
        when(mockGitConfig.getAutoCommitIntervalMinutes()).thenReturn(60);
        scheduler.start();

        scheduler.stop();
        later.elapse(Duration.ofHours(3));

        assertThat(outputCapture.getOutput()).contains("Auto-commit scheduler stopped.");
        assertThat(later.stopped()).isTrue();
        assertThat(committed()).as("nothing is committed once the scheduler has stopped").isEmpty();
    }

    @Test
    public void aCommitIsMadeEachTimeTheIntervalPasses() throws Exception {
        when(mockGitConfig.isAutoCommitEnabled()).thenReturn(true);
        when(mockGitConfig.getCommitTrigger()).thenReturn("oninterval");
        when(mockGitConfig.getCommitMessageTemplate()).thenReturn("Auto-commit: {date} {time}");
        when(mockGitConfig.getAutoCommitIntervalMinutes()).thenReturn(60);

        scheduler.start();
        later.elapse(Duration.ofMinutes(59));
        assertThat(committed()).as("nothing before the first interval is up").isEmpty();

        later.elapse(Duration.ofMinutes(61));

        assertThat(outputCapture.getOutput())
                .contains("Auto-commit scheduler started with interval: 60 minutes.");
        assertThat(committed()).containsExactly("Auto-commit: 2026-03-01 10:00:00",
                                                "Auto-commit: 2026-03-01 11:00:00");
    }

    /** A commit that fails is reported, and the next interval tries again rather than giving up. */
    @Test
    public void aFailedCommitIsReportedAndTheNextIntervalStillCommits() throws Exception {
        when(mockGitConfig.isAutoCommitEnabled()).thenReturn(true);
        when(mockGitConfig.getCommitTrigger()).thenReturn("oninterval");
        when(mockGitConfig.getCommitMessageTemplate()).thenReturn("Auto-commit: {time}");
        when(mockGitConfig.getAutoCommitIntervalMinutes()).thenReturn(10);
        doThrow(new IllegalStateException("the index is locked")).doReturn(true)
                .when(mockGitIntegration).commitEverything(anyString());

        scheduler.start();
        later.elapse(Duration.ofMinutes(20));

        assertThat(outputCapture.getStderr()).contains("Auto-commit failed: the index is locked");
        assertThat(committed()).containsExactly("Auto-commit: 09:10:00", "Auto-commit: 09:20:00");
    }

    /**
     * The interval used to be the literal 60, beside a note saying to make it configurable. A person
     * who wanted a commit every ten minutes had no way to ask for one.
     */
    @Test
    public void testIntervalComesFromConfiguration() throws Exception {
        when(mockGitConfig.isAutoCommitEnabled()).thenReturn(true);
        when(mockGitConfig.getCommitTrigger()).thenReturn("oninterval");
        when(mockGitConfig.getCommitMessageTemplate()).thenReturn("Auto-commit: {date}");
        when(mockGitConfig.getAutoCommitIntervalMinutes()).thenReturn(10);

        scheduler.start();

        assertThat(outputCapture.getOutput())
                .contains("Auto-commit scheduler started with interval: 10 minutes.");
    }

    /**
     * An interval below a minute is not a fast auto-commit, it is an
     * {@code IllegalArgumentException} out of {@code scheduleAtFixedRate} with nothing to say why.
     */
    @Test
    public void testAnIntervalBelowOneMinuteIsRefusedWithAReason() throws Exception {
        when(mockGitConfig.isAutoCommitEnabled()).thenReturn(true);
        when(mockGitConfig.getCommitTrigger()).thenReturn("oninterval");
        when(mockGitConfig.getAutoCommitIntervalMinutes()).thenReturn(0);

        scheduler.start();

        assertThat(outputCapture.getAllOutput())
                .contains("git.autoCommitIntervalMinutes must be at least 1")
                .doesNotContain("Auto-commit scheduler started");
    }

    @Test
    public void testStart_UnknownTrigger() throws Exception {
        when(mockGitConfig.isAutoCommitEnabled()).thenReturn(true);
        when(mockGitConfig.getCommitTrigger()).thenReturn("unknown");

        scheduler.start();

        assertThat(outputCapture.getStderr())
                .contains("Unknown git.commitTrigger value: unknown")
                .contains("Expected");
    }

    @Test
    public void testStart_MissingTriggerIsReportedRatherThanThrown() throws Exception {
        when(mockGitConfig.isAutoCommitEnabled()).thenReturn(true);
        when(mockGitConfig.getCommitTrigger()).thenReturn(null);

        scheduler.start();

        assertThat(outputCapture.getStderr()).contains("Unknown git.commitTrigger value");
    }

    @Test
    public void aBurstOfChangesIsCommittedOnceWhenItHasBeenQuietForFiveSeconds() throws Exception {
        messagesNamingTheMoment();

        scheduler.commitAfterProjectChanges(reporting(3, StandardWatchEventKinds.ENTRY_MODIFY));
        later.elapse(Duration.ofSeconds(4));
        assertThat(committed()).as("the burst has not been quiet long enough").isEmpty();

        later.elapse(Duration.ofSeconds(1));

        assertThat(committed()).containsExactly("Auto-commit: 2026-03-01 09:00:05");
    }

    @Test
    public void aChangeDuringTheQuietSpellStartsItAgain() throws Exception {
        messagesNamingTheMoment();

        scheduler.commitAfterProjectChanges(reporting(1, StandardWatchEventKinds.ENTRY_CREATE));
        later.elapse(Duration.ofSeconds(4));
        scheduler.commitAfterProjectChanges(reporting(1, StandardWatchEventKinds.ENTRY_DELETE));
        later.elapse(Duration.ofSeconds(4));
        assertThat(committed()).as("five quiet seconds have not passed since the last change")
                               .isEmpty();

        later.elapse(Duration.ofSeconds(1));

        assertThat(committed()).containsExactly("Auto-commit: 2026-03-01 09:00:09");
        assertThat(later.waiting()).as("the commit the first change asked for was called off")
                                   .isZero();
    }

    @Test
    public void anOverflowIsNotAChangeToCommit() throws Exception {
        messagesNamingTheMoment();

        scheduler.commitAfterProjectChanges(reporting(1, StandardWatchEventKinds.OVERFLOW));
        later.elapse(Duration.ofMinutes(1));

        assertThat(committed()).isEmpty();
    }

    @Test
    public void testStartWatchService() throws Exception {
        try (MockedStatic<FileSystems> fsMock = mockStatic(FileSystems.class)) {

            when(mockGitConfig.isAutoCommitEnabled()).thenReturn(true);
            when(mockGitConfig.getCommitTrigger()).thenReturn("onchange");
            when(mockGitConfig.getCommitMessageTemplate()).thenReturn("Auto-commit: {date}");

            FileSystem mockFileSystem = mock(FileSystem.class);
            fsMock.when(FileSystems::getDefault).thenReturn(mockFileSystem);
            when(mockFileSystem.newWatchService()).thenReturn(mockWatchService);

            // Mock Files.walkFileTree to avoid actual file system access
            try (MockedStatic<Files> filesMock = mockStatic(Files.class);
                 MockedStatic<Paths> pathsMock = mockStatic(Paths.class)) {
                Path mockCurrentPath = mock(Path.class);
                pathsMock.when(() -> Paths.get(".")).thenReturn(mockCurrentPath);

                filesMock.when(() -> Files.walkFileTree(any(Path.class), any(SimpleFileVisitor.class)))
                         .thenReturn(mockCurrentPath);

                scheduler.start();

                verify(mockFileSystem).newWatchService();
                assertThat(outputCapture.getOutput()).contains("Auto-commit scheduler started with 'onChange' trigger");
            }
        }
    }

    /**
     * A commit writes under {@code .git}, and the run writes under {@code .cadet}; were either
     * watched, each auto-commit would be the change that schedules the next one.
     */
    @Test
    public void testOnChange_WatchesTheProjectButNotGitOrCadet() throws Exception {
        Path project = folder.getRoot().toPath();
        Path sources = Files.createDirectories(project.resolve("src"));
        Path objects = Files.createDirectories(project.resolve(".git").resolve("objects"));
        Path runs    = Files.createDirectories(project.resolve(".cadet").resolve("runs"));
        String wasWorkingDir = System.getProperty("user.dir");
        System.setProperty("user.dir", project.toString());
        try {
            when(mockGitConfig.isAutoCommitEnabled()).thenReturn(true);
            when(mockGitConfig.getCommitTrigger()).thenReturn("onchange");
            when(mockGitConfig.getCommitMessageTemplate()).thenReturn("Auto-commit: {date}");
            scheduler.start();

            Files.writeString(objects.resolve("ab12"), "an object a commit wrote");
            Files.writeString(runs.resolve("ledger.jsonl"), "{}");
            Await.staysFalse("a commit scheduled for bookkeeping", () -> later.waiting() > 0);

            arriveAsOneChange(sources.resolve("Main.java"), "class Main {}");
            Await.until("a commit scheduled for the project's own change",
                        () -> later.waiting() == 1, 30_000);
            later.elapse(Duration.ofSeconds(5));

            assertThat(committed()).containsExactly("Auto-commit: 2026-03-01");
        } finally {
            System.setProperty("user.dir", wasWorkingDir);
        }
    }
}
