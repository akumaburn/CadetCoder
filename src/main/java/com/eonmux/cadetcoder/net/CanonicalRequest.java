package com.eonmux.cadetcoder.net;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.SortedMap;

/**
 * The canonical form of a request, which is what a SigV4 signature is computed over.
 *
 * <p>Every rule here is AWS's, not Java's: the same request written two ways must canonicalize to
 * the same text, and any difference from what AWS computes on its side is a 403 with no further
 * explanation. Each method says which rule it implements and what broke when it followed Java's
 * default instead.</p>
 *
 * <p>Stateless, and therefore safe to use from any thread.</p>
 */
final class CanonicalRequest {

    private CanonicalRequest() {
    }

    /**
     * The canonical request.
     *
     * @param method      the HTTP method
     * @param uri         the full request URI
     * @param signing     the headers that are signed, by canonical name, in canonical order
     * @param payloadHash the hex SHA-256 of the body
     * @return the text whose hash is signed
     */
    static String of(String method, URI uri, SortedMap<String, String> signing, String payloadHash) {
        StringBuilder canonicalHeaders = new StringBuilder();
        for (Map.Entry<String, String> e : signing.entrySet()) {
            canonicalHeaders.append(e.getKey()).append(':').append(e.getValue()).append('\n');
        }
        return method + "\n"
                + path(uri) + "\n"
                + query(uri) + "\n"
                + canonicalHeaders + "\n"
                + signedHeaderNames(signing) + "\n"
                + payloadHash;
    }

    /**
     * The names of the signed headers as the signature lists them.
     *
     * @param signing the headers that are signed, in canonical order
     * @return their names, separated by semicolons
     */
    static String signedHeaderNames(SortedMap<String, String> signing) {
        return String.join(";", signing.keySet());
    }

    /**
     * A header name as it appears in the canonical request: lowercase by ASCII rules.
     *
     * <p>Not {@code toLowerCase()}. That uses the machine's default language, and in Turkish
     * {@code I} lowercases to the dotless {@code ı}: a header named {@code X-Amz-Invocation-Id}
     * was signed and sent as {@code x-amz-ınvocatıon-ıd}, so every signed request from a Turkish
     * machine was rejected, and only from a Turkish machine.</p>
     *
     * @param name the header name as the caller wrote it
     * @return the name AWS will lowercase it to
     */
    static String headerName(String name) {
        return name.toLowerCase(Locale.ROOT);
    }

    /**
     * A header value as it appears in the canonical request.
     *
     * <p>AWS trims the value <em>and</em> collapses each run of whitespace inside it to one space
     * before signing. Trimming alone signed {@code application/json,   charset=utf-8} with the
     * spaces the caller wrote and AWS with one, which is a 403 whose cause is a space.</p>
     *
     * @param value the header value as the caller wrote it
     * @return the value AWS will sign
     */
    static String headerValue(String value) {
        return value == null ? "" : value.trim().replaceAll("\\s+", " ");
    }

    /**
     * The {@code host} header: the host, with the port only when it is not the scheme's default.
     *
     * @param uri the request URI
     * @return the value to sign and send
     */
    static String host(URI uri) {
        String host = uri.getHost();
        int    port = uri.getPort();
        if (port != -1 && !isDefaultPort(uri.getScheme(), port)) {
            return host + ":" + port;
        }
        return host;
    }

    private static boolean isDefaultPort(String scheme, int port) {
        return ("https".equalsIgnoreCase(scheme) && port == 443)
                || ("http".equalsIgnoreCase(scheme) && port == 80);
    }

    private static String path(URI uri) {
        String path = uri.getRawPath();
        if (path == null || path.isEmpty()) {
            return "/";
        }
        // Each path segment must be URI-encoded; '/' separators are preserved. Bedrock
        // model ids can contain ':' and '.', which are left as-is per AWS encoding rules.
        String[] segments = path.split("/", -1);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < segments.length; i++) {
            if (i > 0) {
                sb.append('/');
            }
            sb.append(uriEncode(segments[i]));
        }
        return sb.toString();
    }

    private static String query(URI uri) {
        String query = uri.getRawQuery();
        if (query == null || query.isEmpty()) {
            return "";
        }
        // Sorted by encoded name, then by encoded value -- and a name given more than once keeps
        // every value it was given. A map keyed by name kept only the last, so the signature
        // covered a query the request did not have, which AWS reads as a forged request rather
        // than a mistaken one.
        List<String[]> pairs = new ArrayList<>();
        for (String pair : query.split("&")) {
            pairs.add(encodedPair(pair));
        }
        // By name, then by value -- on the components rather than on the joined string. Joined,
        // "a=2" sorts after "a0=1" because '=' is above '0', which puts the parameters in an order
        // AWS did not sign.
        pairs.sort(Comparator.<String[], String>comparing(p -> p[0]).thenComparing(p -> p[1]));
        StringBuilder sb = new StringBuilder();
        for (String[] pair : pairs) {
            if (sb.length() > 0) {
                sb.append('&');
            }
            sb.append(pair[0]).append('=').append(pair[1]);
        }
        return sb.toString();
    }

    /** One {@code name=value} pair, each side decoded and then encoded the way AWS encodes it. */
    private static String[] encodedPair(String pair) {
        int eq = pair.indexOf('=');
        String name  = eq >= 0 ? pair.substring(0, eq) : pair;
        String value = eq >= 0 ? pair.substring(eq + 1) : "";
        return new String[] {uriEncode(urlDecode(name)), uriEncode(urlDecode(value))};
    }

    private static String urlDecode(String s) {
        try {
            return URLDecoder.decode(s, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException malformedEscape) {
            // A stray '%' the caller meant literally: signed as written, the way AWS reads it.
            return s;
        }
    }

    /**
     * RFC 3986 percent-encoding as required by SigV4: everything but the unreserved characters is
     * encoded, a slash included. A path is encoded one segment at a time, so the slashes between
     * its segments are never seen here.
     *
     * @param input the text to encode
     * @return the encoded text
     */
    static String uriEncode(String input) {
        StringBuilder result = new StringBuilder();
        for (byte b : input.getBytes(StandardCharsets.UTF_8)) {
            char ch = (char) (b & 0xFF);
            if (isUnreserved(ch)) {
                result.append(ch);
            } else {
                result.append('%').append(String.format("%02X", b & 0xFF));
            }
        }
        return result.toString();
    }

    /** RFC 3986's unreserved characters, the only ones SigV4 leaves as they are. */
    private static boolean isUnreserved(char ch) {
        return (ch >= 'A' && ch <= 'Z') || (ch >= 'a' && ch <= 'z') || (ch >= '0' && ch <= '9')
                || ch == '_' || ch == '-' || ch == '~' || ch == '.';
    }
}
