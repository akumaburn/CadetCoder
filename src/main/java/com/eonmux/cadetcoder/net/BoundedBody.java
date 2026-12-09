package com.eonmux.cadetcoder.net;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CoderResult;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

/**
 * Reads a response body into memory and stops at a byte ceiling.
 *
 * <h2>Why the ceiling counts bytes and not characters</h2>
 *
 * <p>A character ceiling bounds nothing: the reader has to decode before it can count, so the
 * decoder has already consumed however much the server chose to send. The raw stream is the only
 * place a limit actually holds.</p>
 *
 * <h2>Why a line-at-a-time ceiling is not one either</h2>
 *
 * <p>Checking the accumulated length after each {@code readLine} bounds nothing, because the line
 * has to be complete before the check can run. A server that sends a gigabyte with no newline in it
 * is read whole, and the check that was meant to stop it never gets a turn.</p>
 *
 * <h2>Why the cut is fed to the decoder as "more may follow"</h2>
 *
 * <p>Byte counting bounds memory but says nothing about where characters begin, so a ceiling of 64
 * lands one byte inside the 22nd three-byte character. Told that is the end of the input, the
 * decoder is obliged to call those bytes malformed and emit a replacement mark, so every truncated
 * page ends in a character the server never sent. Telling it more may follow instead leaves the
 * incomplete tail unconsumed, and it is simply dropped -- which is what truncation means.</p>
 */
public final class BoundedBody {

    /** How much is taken from the socket at a time. */
    private static final int CHUNK_BYTES = 8192;

    private BoundedBody() {
    }

    /**
     * The charset a {@code Content-Type} header declares, e.g.
     * {@code text/html; charset=ISO-8859-1}.
     *
     * @param contentType the header value, or {@code null} when the server sent none
     * @return the declared charset, or UTF-8 when the header is absent, carries no charset, or names
     *         one this JVM does not have
     */
    public static Charset charsetOf(String contentType) {
        if (contentType == null) {
            return StandardCharsets.UTF_8;
        }
        for (String part : contentType.split(";")) {
            String token = part.trim();
            if (token.regionMatches(true, 0, "charset=", 0, "charset=".length())) {
                return named(token.substring("charset=".length()).trim());
            }
        }
        return StandardCharsets.UTF_8;
    }

    /** One charset name, unquoted, falling back to UTF-8 rather than failing the fetch. */
    private static Charset named(String name) {
        String unquoted = name;
        if (unquoted.length() >= 2 && unquoted.charAt(0) == '"'
            && unquoted.charAt(unquoted.length() - 1) == '"') {
            unquoted = unquoted.substring(1, unquoted.length() - 1);
        }
        try {
            return Charset.forName(unquoted);
        } catch (IllegalArgumentException unknownOrMalformed) {
            // IllegalCharsetNameException and UnsupportedCharsetException both land here: a name
            // this JVM cannot decode is no reason to fail the fetch.
            return StandardCharsets.UTF_8;
        }
    }

    /**
     * Reads {@code raw} into {@code out}, decoding through {@code charset} and stopping once
     * {@code limitBytes} bytes have been taken from the stream.
     *
     * @param raw        the response body
     * @param charset    what to decode it as
     * @param limitBytes how much of it to take
     * @param out        where the decoded text goes
     * @return {@code true} when the body was cut at the ceiling, {@code false} when it fitted
     * @throws IOException if the body cannot be read
     */
    public static boolean readInto(InputStream raw, Charset charset, long limitBytes,
                                   StringBuilder out) throws IOException {
        if (raw == null || charset == null || out == null) {
            throw new IllegalArgumentException("a bounded read needs a stream, a charset and "
                                               + "somewhere to put the result");
        }
        Decoding decoding = new Decoding(charset, out);
        byte[]   chunk    = new byte[CHUNK_BYTES];
        long     taken    = 0;
        while (taken < limitBytes && decoding.room() > 0) {
            int wanted = (int) Math.min(decoding.room(), limitBytes - taken);
            int read   = raw.read(chunk, 0, wanted);
            if (read == -1) {
                decoding.finish();
                return false;
            }
            taken += read;
            decoding.take(chunk, read);
        }

        // One byte past the ceiling tells a truncated body from one that happened to end there.
        if (raw.read() == -1) {
            decoding.finish();
            return false;
        }
        return true;
    }

    /**
     * One body being decoded: bytes go in as they are read, characters come out into the caller's
     * buffer. Confined to the thread reading the body.
     */
    private static final class Decoding {

        private final CharsetDecoder decoder;
        private final ByteBuffer     pending = ByteBuffer.allocate(CHUNK_BYTES);
        private final CharBuffer     decoded = CharBuffer.allocate(CHUNK_BYTES);
        private final StringBuilder  out;

        /** Whether the body has ended, which tells the decoder no more bytes will follow. */
        private boolean ended;

        Decoding(Charset charset, StringBuilder out) {
            this.decoder = charset.newDecoder()
                                  .onMalformedInput(CodingErrorAction.REPLACE)
                                  .onUnmappableCharacter(CodingErrorAction.REPLACE);
            this.out = out;
        }

        /** @return how many more bytes the next read may take */
        int room() {
            return pending.remaining();
        }

        /** Decodes a chunk, more of the body possibly following it. */
        void take(byte[] chunk, int length) {
            pending.put(chunk, 0, length);
            pending.flip();
            decodeAvailable();
            // Anything the decoder could not yet make sense of is the start of a character whose
            // remaining bytes are in the next chunk, so it is kept for that chunk to complete.
            pending.compact();
        }

        /** The body ended on its own, so whatever is left really is the end of it. */
        void finish() {
            ended = true;
            pending.flip();
            decodeAvailable();
            while (!decoder.flush(decoded).isUnderflow()) {
                emit();
            }
            emit();
        }

        /** Decodes everything currently readable, making room whenever the character buffer fills. */
        private void decodeAvailable() {
            CoderResult result;
            do {
                result = decoder.decode(pending, decoded, ended);
                emit();
            } while (result.isOverflow());
        }

        /** Moves what has been decoded so far into the caller's buffer and clears the staging one. */
        private void emit() {
            decoded.flip();
            out.append(decoded);
            decoded.clear();
        }
    }
}
