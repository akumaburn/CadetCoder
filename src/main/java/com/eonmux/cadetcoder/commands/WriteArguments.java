package com.eonmux.cadetcoder.commands;

import java.util.Optional;

/**
 * The argv of {@code write}, read the way the dispatcher hands it over.
 *
 * <p>The flags {@code -i}/{@code --interactive} and {@code -f}/{@code --force} are recognized in
 * any position. The first other token is the file path, and the first token after it is the
 * content, kept verbatim: the dispatcher, or a quoted CLI argument, delivers the content as one
 * token. A {@code --} token ends option parsing, so later tokens are positional even when they
 * start with {@code -}.</p>
 *
 * <p>Content is not re-joined from whitespace-split tokens, because that would collapse runs of
 * whitespace inside it. Tokens after the first content token are appended with a single space,
 * only so that unquoted multi-token CLI input still writes something sensible.</p>
 *
 * <p>Immutable.</p>
 */
final class WriteArguments {

    private final String       unknownOption;
    private final WriteRequest request;

    private WriteArguments(String unknownOption, WriteRequest request) {
        this.unknownOption = unknownOption;
        this.request       = request;
    }

    /**
     * Reads a {@code write} command line.
     *
     * @param args  the tokens after the command name
     * @param log  the command's log, which records each flag and the file path in the order they
     *             are read
     * @return what the tokens ask for
     */
    static WriteArguments read(String[] args, CommandLog log) {
        TokenReader reader = new TokenReader(log);
        for (String arg : args) {
            if (!reader.take(arg)) {
                return new WriteArguments(arg, null);
            }
        }
        return new WriteArguments(null, reader.request());
    }

    /**
     * The token in the file-path position that looks like an option this command does not know.
     * Such a path has to follow {@code --}.
     *
     * @return the unknown option, or empty when there is none
     */
    Optional<String> unknownOption() {
        return Optional.ofNullable(unknownOption);
    }

    /**
     * The write the tokens describe.
     *
     * @return the request, or empty when the tokens name no file or hold an unknown option
     */
    Optional<WriteRequest> request() {
        return Optional.ofNullable(request);
    }

    /** The state of one pass over the tokens. Not thread-safe; used by one {@link #read} call. */
    private static final class TokenReader {

        private final CommandLog    log;
        private final StringBuilder content = new StringBuilder();
        private String              targetPath;
        private boolean             contentSet;
        private boolean             interactive;
        private boolean             force;
        private boolean             positionalOnly;

        TokenReader(CommandLog log) {
            this.log = log;
        }

        /**
         * Takes the next token.
         *
         * @return {@code false} when the token is an unknown option in the file-path position
         */
        boolean take(String arg) {
            if (!positionalOnly && takeOption(arg)) {
                return true;
            }
            if (targetPath == null && !positionalOnly && arg.startsWith("-")) {
                return false;
            }
            takePositional(arg);
            return true;
        }

        private boolean takeOption(String arg) {
            if ("--".equals(arg)) {
                positionalOnly = true;
                return true;
            }
            if ("-i".equals(arg) || "--interactive".equals(arg)) {
                interactive = true;
                log.step("Setting mode", "Interactive input enabled");
                return true;
            }
            if ("-f".equals(arg) || "--force".equals(arg)) {
                force = true;
                log.step("Setting mode", "Force overwrite enabled");
                return true;
            }
            return false;
        }

        private void takePositional(String arg) {
            if (targetPath == null) {
                targetPath = arg;
                log.step("Parsing arguments", "File: " + targetPath);
            } else if (contentSet) {
                content.append(' ').append(arg);
            } else {
                content.append(arg);
                contentSet = true;
            }
        }

        WriteRequest request() {
            if (targetPath == null) {
                return null;
            }
            return new WriteRequest(targetPath, content.toString(), interactive, force);
        }
    }
}
