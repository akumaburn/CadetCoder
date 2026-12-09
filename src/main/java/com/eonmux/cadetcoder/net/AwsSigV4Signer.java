package com.eonmux.cadetcoder.net;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * AWS Signature Version 4 request signer. Used by the Amazon Bedrock connector to
 * authenticate Converse API calls when no bearer API key is supplied.
 *
 * <p>Implements the algorithm documented at
 * <a href="https://docs.aws.amazon.com/general/latest/gr/sigv4_signing.html">AWS SigV4</a>; the
 * canonical form it signs is built by {@link CanonicalRequest}.</p>
 *
 * <p>Stateless, and therefore safe to use from any thread.</p>
 */
public final class AwsSigV4Signer {

    private static final String ALGORITHM = "AWS4-HMAC-SHA256";
    private static final DateTimeFormatter AMZ_DATE_TIME =
            DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter AMZ_DATE =
            DateTimeFormatter.ofPattern("yyyyMMdd").withZone(ZoneOffset.UTC);

    private AwsSigV4Signer() { }

    /**
     * Immutable AWS credential bundle.
     *
     * <p>A class rather than a record on purpose: a record's generated {@code toString} would print
     * the secret key into any log line or message that mentions the credentials.</p>
     */
    public static final class Credentials {
        private final String accessKeyId;
        private final String secretAccessKey;
        private final String sessionToken; // nullable

        /**
         * @param accessKeyId     the access key id
         * @param secretAccessKey the secret key
         * @param sessionToken    the session token of temporary credentials, or {@code null}
         */
        public Credentials(String accessKeyId, String secretAccessKey, String sessionToken) {
            this.accessKeyId     = accessKeyId;
            this.secretAccessKey = secretAccessKey;
            this.sessionToken    = sessionToken;
        }

        public String getAccessKeyId()     { return accessKeyId; }
        public String getSecretAccessKey() { return secretAccessKey; }
        public String getSessionToken()    { return sessionToken; }

        /** Resolves credentials from the standard AWS environment variables, or null. */
        public static Credentials fromEnvironment() {
            String access = System.getenv("AWS_ACCESS_KEY_ID");
            String secret = System.getenv("AWS_SECRET_ACCESS_KEY");
            if (access == null || access.isBlank() || secret == null || secret.isBlank()) {
                return null;
            }
            String session = System.getenv("AWS_SESSION_TOKEN");
            return new Credentials(access, secret, (session != null && !session.isBlank()) ? session : null);
        }
    }

    /**
     * Where a signature is valid: one service in one region.
     *
     * @param region  AWS region, e.g. {@code us-east-1}
     * @param service AWS service name, e.g. {@code bedrock}
     */
    public record SigningScope(String region, String service) {
    }

    /**
     * The parts of a request a signature covers.
     *
     * @param method  HTTP method, e.g. {@code POST}
     * @param uri     the full request URI
     * @param headers headers that participate in signing, e.g. {@code content-type}; may be null
     * @param payload the request body; null or empty for none
     */
    public record SignableRequest(String method, URI uri, Map<String, String> headers, byte[] payload) {

        /** Copies what it is given, so a request cannot change after it is signed. */
        public SignableRequest {
            headers = headers == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(headers));
            payload = payload == null ? new byte[0] : payload.clone();
        }

        /** @return a copy of the body */
        @Override
        public byte[] payload() {
            return payload.clone();
        }
    }

    /**
     * Computes the complete set of headers (including {@code Authorization}) to send with
     * a signed request. The returned map includes {@code host}, {@code x-amz-date},
     * {@code x-amz-content-sha256}, any caller-supplied headers, and the session
     * token header when present. The {@code host} value is the one an HTTP client derives from the
     * URI, so a client that writes that header itself, as {@link java.net.http.HttpClient} does,
     * sends what was signed without being given it.
     *
     * @param request what is signed
     * @param scope   the region and service the signature is for
     * @param creds   AWS credentials
     * @param time    the signing timestamp
     * @return headers to apply to the outbound request, by lowercase name
     */
    public static Map<String, String> signedHeaders(SignableRequest request, SigningScope scope,
                                                    Credentials creds, Instant time) {
        String amzDateTime = AMZ_DATE_TIME.format(time);
        String dateStamp   = AMZ_DATE.format(time);
        String payloadHash = sha256Hex(request.payload());

        TreeMap<String, String> signing = signingHeaders(request, creds, amzDateTime, payloadHash);
        String canonicalRequest = CanonicalRequest.of(request.method(), request.uri(), signing, payloadHash);

        String credentialScope = dateStamp + "/" + scope.region() + "/" + scope.service() + "/aws4_request";
        byte[] signingKey = getSignatureKey(creds.getSecretAccessKey(), dateStamp, scope.region(),
                                            scope.service());
        String signature  = hex(hmacSha256(signingKey,
                                           stringToSign(amzDateTime, credentialScope, canonicalRequest)));

        // Return everything the caller should set on the wire.
        TreeMap<String, String> result = new TreeMap<>(signing);
        result.put("authorization", ALGORITHM
                + " Credential=" + creds.getAccessKeyId() + "/" + credentialScope
                + ", SignedHeaders=" + CanonicalRequest.signedHeaderNames(signing)
                + ", Signature=" + signature);
        return result;
    }

    /** What the signing key signs: the algorithm, the time, the scope and the canonical request's hash. */
    private static String stringToSign(String amzDateTime, String credentialScope, String canonicalRequest) {
        return ALGORITHM + "\n"
                + amzDateTime + "\n"
                + credentialScope + "\n"
                + sha256Hex(canonicalRequest.getBytes(StandardCharsets.UTF_8));
    }

    /** The headers that are signed, by canonical name and therefore in canonical order. */
    private static TreeMap<String, String> signingHeaders(SignableRequest request, Credentials creds,
                                                          String amzDateTime, String payloadHash) {
        TreeMap<String, String> signing = new TreeMap<>();
        for (Map.Entry<String, String> e : request.headers().entrySet()) {
            signing.put(CanonicalRequest.headerName(e.getKey()), CanonicalRequest.headerValue(e.getValue()));
        }
        signing.put("host", CanonicalRequest.host(request.uri()));
        signing.put("x-amz-date", amzDateTime);
        signing.put("x-amz-content-sha256", payloadHash);
        if (creds.getSessionToken() != null) {
            signing.put("x-amz-security-token", creds.getSessionToken());
        }
        return signing;
    }

    // --- crypto ----------------------------------------------------------

    /** Derives the SigV4 signing key. Exposed for testing against AWS's published vector. */
    public static byte[] getSignatureKey(String secretKey, String dateStamp, String region, String service) {
        byte[] kSecret  = ("AWS4" + secretKey).getBytes(StandardCharsets.UTF_8);
        byte[] kDate    = hmacSha256(kSecret, dateStamp);
        byte[] kRegion  = hmacSha256(kDate, region);
        byte[] kService = hmacSha256(kRegion, service);
        return hmacSha256(kService, "aws4_request");
    }

    /**
     * @param key  the HMAC key, not empty
     * @param data the text to authenticate
     * @return its HMAC-SHA256
     * @throws IllegalStateException when the JVM cannot compute one, or the key is empty
     */
    public static byte[] hmacSha256(byte[] key, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new IllegalStateException("HMAC-SHA256 failed", e);
        }
    }

    public static String sha256Hex(String data) {
        return sha256Hex(data.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * @param data the bytes to hash
     * @return their SHA-256, in lowercase hex
     * @throws IllegalStateException when the JVM has no SHA-256, which every JVM is required to have
     */
    public static String sha256Hex(byte[] data) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return hex(md.digest(data));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 failed", e);
        }
    }

    public static String hex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }
}
