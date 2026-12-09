package com.eonmux.cadetcoder.logging;

/**
 * One request made over a network protocol, as a log line names it.
 *
 * @param protocol  the protocol, such as {@code HTTPS} or {@code Git}
 * @param endpoint  where the request went
 * @param operation what was asked, such as {@code POST} or {@code push}
 */
public record ProtocolCall(String protocol, String endpoint, String operation) {
}
