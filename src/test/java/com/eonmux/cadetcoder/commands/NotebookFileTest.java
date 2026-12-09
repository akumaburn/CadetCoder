package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.context.FilePathResolver;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.util.ProjectTreeWalk;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.Assume.assumeTrue;

/**
 * Finding, reading and writing a notebook file.
 */
public class NotebookFileTest {

    @Rule
    public TemporaryFolder project = new TemporaryFolder();

    private TestOutputCapture output;
    private String            wasWorkingDir;

    @Before
    public void setUp() {
        wasWorkingDir = System.getProperty("user.dir");
        System.setProperty("user.dir", project.getRoot().getAbsolutePath());
        output = new TestOutputCapture();
        output.startCapture();
    }

    @After
    public void tearDown() {
        output.stopCapture();
        System.setProperty("user.dir", wasWorkingDir);
    }

    private Path notebook(String name, String json) throws Exception {
        Path file = project.getRoot().toPath().resolve(name);
        Files.writeString(file, json);
        return file;
    }

    @Test
    public void aNotebookThatIsThereIsFoundFromTheWorkingDirectory() throws Exception {
        Path file = notebook("analysis.ipynb", "{}");

        assertThat(NotebookFile.locate("analysis.ipynb", resolver())).isEqualTo(file);
    }

    @Test
    public void aNotebookThatIsNotThereIsReportedAndNotFound() {
        assertThat(NotebookFile.locate("missing.ipynb", resolver())).isNull();
        assertThat(output.getAllOutput()).contains("missing.ipynb");
    }

    @Test
    public void aNotebookIsReadAsJson() throws Exception {
        Path file = notebook("n.ipynb", "{\"cells\": [{\"id\": \"a\"}]}");

        JsonNode read = NotebookFile.read(file);

        assertThat(read.get("cells").get(0).get("id").asText()).isEqualTo("a");
    }

    @Test
    public void anEmptyNotebookFileReadsAsAMissingNode() throws Exception {
        Path file = notebook("empty.ipynb", "");

        assertThat(NotebookFile.read(file).isMissingNode()).isTrue();
    }

    @Test
    public void aFileThatIsNotJsonCannotBeRead() throws Exception {
        Path file = notebook("broken.ipynb", "not json");

        assertThatThrownBy(() -> NotebookFile.read(file)).isInstanceOf(java.io.IOException.class);
    }

    @Test
    public void aWrittenNotebookIsPrettyPrintedJson() throws Exception {
        Path     file     = notebook("n.ipynb", "{}");
        JsonNode contents = new ObjectMapper().readTree("{\"cells\":[],\"nbformat\":4}");

        NotebookFile.write(file, contents);

        String written = Files.readString(file);
        assertThat(written).contains("\n").contains("\"nbformat\" : 4");
        assertThat(new ObjectMapper().readTree(written)).isEqualTo(contents);
    }

    @Test
    public void aWrittenNotebookKeepsItsPermissions() throws Exception {
        assumeTrue(FileSystems.getDefault().supportedFileAttributeViews().contains("posix"));
        Path file = notebook("shared.ipynb", "{}");
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-r--r--"));

        NotebookFile.write(file, new ObjectMapper().readTree("{\"cells\":[]}"));

        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(file)))
                .isEqualTo("rw-r--r--");
    }

    @Test
    public void writingANotebookLeavesNoStagingFileBehind() throws Exception {
        Path file = notebook("n.ipynb", "{}");

        NotebookFile.write(file, new ObjectMapper().readTree("{\"cells\":[]}"));

        try (var entries = Files.list(project.getRoot().toPath())) {
            assertThat(entries.map(p -> p.getFileName().toString())).containsExactly("n.ipynb");
        }
    }

    private static FilePathResolver resolver() {
        return new FilePathResolver(new ProjectTreeWalk(new Configuration().getIndexing()));
    }
}
