package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.parsing.AIAction;
import com.eonmux.cadetcoder.util.FailureReason;
import com.eonmux.cadetcoder.util.ProjectTreeWalk;

import java.util.Map;

/**
 * Mending an action that failed for a reason the loop can put right itself.
 *
 * <h2>Why only two failures are mendable</h2>
 *
 * <p>Mending an action means acting on a guess about what the model meant, so it is worth doing only
 * where the guess is nearly certain. Two failures qualify: a file that is not where the model said
 * but is somewhere this conversation has already seen, and a {@code write} given a path and no
 * content, which means the empty file it named. Everything else -- a refused path, a missing search
 * pattern, a file the process may not read -- has no answer that can be inferred from the failure,
 * and inventing one produces an action the user never asked for.</p>
 *
 * <p>Not thread-safe: it belongs to one conversation, whose actions run one at a time.</p>
 */
final class ActionRecovery {

    /** The prefix a validation failure uses to name the command whose arguments were wrong. */
    private static final String INVALID_ARGUMENTS = "invalid_arguments_for_";

    private final LoggingCommandSupport log;
    private final ProjectFileSearch     files;
    private final FilenameSimilarity    names;

    /**
     * @param log      where to record what was mended and what was not
     * @param treeWalk what a search of the project for a misnamed file skips
     * @param found    what earlier searches of the run found, which this one adds to
     */
    ActionRecovery(LoggingCommandSupport log, ProjectTreeWalk treeWalk, FileSearchMemory found) {
        this.log   = log;
        this.files = new ProjectFileSearch(log, treeWalk, found);
        this.names = new FilenameSimilarity(log);
    }

    /**
     * Whether a failure is one of the kinds anything here can put right.
     *
     * @param action       the action that failed
     * @param errorType    which kind of failure it was
     * @param errorDetails what specifically went wrong
     * @return {@code true} when {@link #mended} is worth calling
     */
    static boolean isMendable(AIAction action, String errorType, String errorDetails) {
        if (action == null || errorType == null) {
            return false;
        }
        return ActionOutcome.FILE_NOT_FOUND.equals(errorType)
               || (ActionOutcome.VALIDATION.equals(errorType)
                   && errorDetails != null && errorDetails.startsWith(INVALID_ARGUMENTS));
    }

    /**
     * The same action with the mistake corrected.
     *
     * <p>Mending is an optional repair of an action that has already failed, worked out from what
     * the model wrote: whatever stops it is logged, and the action's own failure stands.</p>
     *
     * @param action       the action that failed
     * @param errorType    which kind of failure it was
     * @param errorDetails what specifically went wrong
     * @param context      the conversation, which knows what files it has already found
     * @return the corrected action, or {@code null} when nothing here can correct it
     */
    AIAction mended(AIAction action, String errorType, String errorDetails,
                                ChatContext context) {
        if (!isMendable(action, errorType, errorDetails)) {
            return null;
        }
        try {
            if (ActionOutcome.FILE_NOT_FOUND.equals(errorType)) {
                return fileFoundElsewhere(action, context);
            }
            return writeWithEmptyContent(action, errorDetails);
        } catch (RuntimeException e) {
            log.logWarning("Error Recovery", "The failed action could not be mended: "
                                             + FailureReason.of(e));
            return null;
        }
    }

    /**
     * The action pointed at a file that really is there.
     *
     * <p>What this conversation has already found comes first: a path proved to exist a moment ago
     * beats one the project structure suggests. The walk is the fallback.</p>
     */
    private AIAction fileFoundElsewhere(AIAction action, ChatContext context) {
        String filePath = firstArgument(action);
        String fileName = filePath == null ? null : names.baseFilename(filePath);
        if (fileName == null || fileName.isEmpty()) {
            return null;
        }
        String similar = similarFoundFile(fileName, context.getFoundFiles());
        if (similar != null) {
            log.logDebug("Error Recovery", "Found similar file: " + similar + " for " + filePath);
            return pointedAt(action, similar);
        }
        String found = files.locate(fileName);
        if (found != null && !found.isEmpty()) {
            log.logDebug("Error Recovery", "Found file by searching: " + found + " for " + filePath);
            return pointedAt(action, found);
        }
        return null;
    }

    /** The action's first argument, or {@code null} when it has none worth reading as a path. */
    private static String firstArgument(AIAction action) {
        String[] arguments = action.arguments();
        if (arguments.length == 0) {
            return null;
        }
        String first = arguments[0];
        return first == null || first.isEmpty() ? null : first;
    }

    /** Where this conversation found a file whose name is like {@code fileName}, if it did. */
    private String similarFoundFile(String fileName, Map<String, String> foundFiles) {
        for (Map.Entry<String, String> entry : foundFiles.entrySet()) {
            if (names.areSimilar(fileName, entry.getKey())) {
                return entry.getValue();
            }
        }
        return null;
    }

    /**
     * A {@code write} that named a path and nothing else, given the empty content it meant.
     *
     * <p>Only for {@code write}, and only when the failure named {@code write}: a validation failure
     * reported for one command must not rewrite another.</p>
     */
    private static AIAction writeWithEmptyContent(AIAction action,
                                                              String errorDetails) {
        String   command   = action.command();
        String[] arguments = action.arguments();
        if (command == null
            || !command.equals(errorDetails.substring(INVALID_ARGUMENTS.length()))
            || !"write".equals(command)
            || arguments.length != 1) {
            return null;
        }
        return new AIAction(command, new String[] {arguments[0], ""},
                                        action.explanation() + " (fixed args)");
    }

    /** The same action, aimed at a different file. */
    private static AIAction pointedAt(AIAction action, String filePath) {
        String[] arguments = action.arguments();
        arguments[0] = filePath;
        return new AIAction(action.command(), arguments,
                                        action.explanation() + " (recovered)");
    }
}
