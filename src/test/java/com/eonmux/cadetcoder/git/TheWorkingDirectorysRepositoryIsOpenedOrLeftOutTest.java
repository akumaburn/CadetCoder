package com.eonmux.cadetcoder.git;

import com.eonmux.cadetcoder.OnFirstUse;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.testing.TestServices;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import org.mockito.MockedConstruction;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mockConstruction;

/**
 * Git is optional: the repository the tool runs in is opened when a command needs it, and a
 * directory that cannot be opened as one is reported and left out rather than failing the run.
 */
public class TheWorkingDirectorysRepositoryIsOpenedOrLeftOutTest {

    private TestOutputCapture outputCapture;

    @Before
    public void setUp() {
        outputCapture = new TestOutputCapture();
    }

    @After
    public void tearDown() {
        outputCapture.restore();
    }

    @Test
    public void aRepositoryThatOpensIsHandedOverQuietly() {
        try (MockedConstruction<GitIntegration> gitMock = mockConstruction(GitIntegration.class)) {
            Optional<GitIntegration> git = WorkingDirectoryRepository.open();

            assertThat(git).containsSame(gitMock.constructed().get(0));
            // No success message is output when initialization succeeds
            assertThat(outputCapture.getStderr()).isEmpty();
        }
    }

    @Rule
    public TemporaryFolder notARepository = new TemporaryFolder();

    @Test
    public void aRepositoryThatWillNotOpenIsLeftOutAndTheReasonIsSaid() {
        assertThat(WorkingDirectoryRepository.open(notARepository.getRoot())).isEmpty();
        assertThat(outputCapture.getStderr()).contains("Git integration failed to initialize:");
    }

    @Test
    public void eachOpeningIsAFreshAttempt() {
        assertThat(WorkingDirectoryRepository.open(notARepository.getRoot())).isEmpty();

        try (MockedConstruction<GitIntegration> ignored = mockConstruction(GitIntegration.class)) {
            assertThat(WorkingDirectoryRepository.open()).isPresent();
        }
    }

    @Test
    public void aRunOpensItOnceAndOnlyWhenAsked() {
        OnFirstUse<Optional<GitIntegration>> repository =
                TestServices.create().services().repository();

        try (MockedConstruction<GitIntegration> gitMock = mockConstruction(GitIntegration.class)) {
            assertThat(repository.ifMade()).as("nothing asked for it yet").isEmpty();

            Optional<GitIntegration> first = repository.get();

            assertThat(repository.get()).isSameAs(first);
            assertThat(gitMock.constructed()).hasSize(1);
        }
    }
}
