package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.parsing.AIAction;
import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.testing.ManualTicker;
import com.eonmux.cadetcoder.testing.TestServices;
import com.eonmux.cadetcoder.util.ProjectTreeWalk;
import org.junit.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Path repair touches the argument that is a path, and nothing else.
 *
 * <p><b>The defect</b>: {@code substituteFoundPaths} walked EVERY argument of every action and
 * replaced any that looked like a stand-in path. {@code grep}'s first argument is a search PATTERN
 * and {@code bash}'s is a whole command line, so a pattern containing the word "placeholder", or a
 * shell command mentioning {@code src/main/java/com/example/}, was silently rewritten into a file
 * path -- the model was told "Substituting ... with ..." and a different command ran. For
 * {@code bash} the rewrite happened BEFORE the shell policy screened it, so what was screened and
 * executed was not what the model asked for; the screen's own comment says a command must not be
 * rewritten for exactly that reason.</p>
 *
 * <p>{@link PathArgument} already answers "which argument of this command is a path", and is the
 * table the path checks in {@code ActionRun} consult. This is the same question, so it is the same
 * answer.</p>
 */
public class OnlyApathArgumentIsRepairedAsApathTest {

    private final ChatCommand chat  = TestServices.create().command(ChatCommand.class);
    private final ActionPaths paths = new ActionPaths(chat,
                                                      new ProjectTreeWalk(new Configuration().getIndexing()),
                                                      new FileSearchMemory(ManualTicker.standing()));

    private ChatContext conversationThatFound(String name, String where) {
        ChatContext context = new ChatContext();
        context.rememberFoundFile(name, where);
        return context;
    }

    private static AIAction action(String command, String... arguments) {
        return new AIAction(command, arguments, "because the task needs it");
    }

    @Test
    public void ashellCommandLineIsNotTreatedAsApath() {
        AIAction shell =
                action("bash", "ls src/main/java/com/example/");

        AIAction repaired = paths.substituteFoundPaths(
                shell, conversationThatFound("Example.java", "src/main/java/app/Example.java"));

        assertThat(repaired.arguments()).containsExactly("ls src/main/java/com/example/");
    }

    @Test
    public void asearchPatternIsNotTreatedAsApath() {
        AIAction search = action("grep", "placeholder", "--path=src");

        AIAction repaired = paths.substituteFoundPaths(
                search, conversationThatFound("Example.java", "src/main/java/app/Example.java"));

        assertThat(repaired.arguments()).containsExactly("placeholder", "--path=src");
    }

    /** {@code glob}'s argument is a pattern too, and the path it searches is an option. */
    @Test
    public void aglobPatternIsNotTreatedAsApath() {
        AIAction glob = action("glob", "**/Example.java");

        AIAction repaired = paths.substituteFoundPaths(
                glob, conversationThatFound("Example.java", "src/main/java/app/Example.java"));

        assertThat(repaired.arguments()).containsExactly("**/Example.java");
    }

    /** The repair the feature exists for still happens. */
    @Test
    public void abareFilenameInApathArgumentIsStillRepaired() {
        AIAction read = action("read", "Example.java");

        AIAction repaired = paths.substituteFoundPaths(
                read, conversationThatFound("Example.java", "src/main/java/app/Example.java"));

        assertThat(repaired.arguments()).containsExactly("src/main/java/app/Example.java");
    }

    /** {@code suggest} takes its path second, so the first argument is left alone. */
    @Test
    public void thesuggestionTypeIsNotTreatedAsApath() {
        AIAction suggest = action("suggest", "tests", "Example.java");

        AIAction repaired = paths.substituteFoundPaths(
                suggest, conversationThatFound("Example.java", "src/main/java/app/Example.java"));

        assertThat(repaired.arguments())
                .containsExactly("tests", "src/main/java/app/Example.java");
    }

    /** {@code multiread} takes a list of paths, and every one of them is repairable. */
    @Test
    public void everyPathOfAmultireadIsRepaired() {
        AIAction multiread =
                action("multiread", "Example.java", "Other.java", "--limit=40");

        ChatContext context = conversationThatFound("Example.java", "src/main/java/app/Example.java");
        context.rememberFoundFile("Other.java", "src/main/java/app/Other.java");
        AIAction repaired = paths.substituteFoundPaths(multiread, context);

        assertThat(repaired.arguments())
                .containsExactly("src/main/java/app/Example.java",
                                 "src/main/java/app/Other.java",
                                 "--limit=40");
    }

    /** Tracking what an action found is bookkeeping: when it fails, the action is not failed. */
    @Test
    public void bookkeepingThatFailsDoesNotFailTheActionThatRan() {
        ChatContext context = new ChatContext();

        paths.trackFoundFiles(new AIAction("glob", new String[] {null}, "find the sources"),
                              context);

        assertThat(context.getFoundFiles()).isEmpty();
    }
}
