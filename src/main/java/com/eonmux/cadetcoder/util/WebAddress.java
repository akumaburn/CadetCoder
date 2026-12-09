package com.eonmux.cadetcoder.util;

import java.net.MalformedURLException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.util.regex.Pattern;

/**
 * Validates, normalizes and repairs the URLs a model or a person asks to fetch.
 *
 * <p>Stateless, and safe to use from any thread.</p>
 */
public final class WebAddress {

    /** A host name and optional path, without the protocol in front of it. */
    private static final Pattern URL_WITHOUT_PROTOCOL = Pattern.compile(
            "^([a-zA-Z0-9][-a-zA-Z0-9]*\\.)+[a-zA-Z0-9][-a-zA-Z0-9]*(/.*)?$"
    );

    /** The domains and markers that tutorials and templates use in place of a real address. */
    private static final Pattern PLACEHOLDER_URL = Pattern.compile(
            "example\\.com|placeholder\\.com|example\\.org|example\\.net|" +
            "domain\\.com|yourdomain\\.com|site\\.com|website\\.com|" +
            "url\\.com|<url>|\\[url\\]|\\{url\\}|URL_HERE"
    );

    /** The common misspellings of a protocol. */
    private static final Pattern URL_TYPO = Pattern.compile(
            "^(htps?://|htttp://|htpps://|https;//|http;//).*"
    );

    private static final String HTTPS = "https://";

    /** Shortest URL whose trailing slash may go: anything shorter is a bare protocol. */
    private static final int SHORTEST_TRIMMABLE_LENGTH = 9;

    private WebAddress() {
    }

    /**
     * Validates a URL string.
     *
     * @param urlString The URL string to validate
     * @return ValidationResult containing validation status and message
     */
    public static ValidationResult validateURL(String urlString) {
        if (urlString == null || urlString.trim().isEmpty()) {
            return ValidationResult.invalid("URL cannot be empty");
        }
        if (isPlaceholderURL(urlString)) {
            return ValidationResult.invalid("Placeholder URL detected: " + urlString);
        }
        String normalizedURL = normalizeURL(urlString);
        try {
            String problem = problemWith(new URI(normalizedURL));
            if (problem != null) {
                return ValidationResult.invalid(problem);
            }
            new URL(normalizedURL);
            return ValidationResult.VALID;
        } catch (URISyntaxException e) {
            return ValidationResult.invalid("Invalid URL format: " + e.getMessage());
        } catch (MalformedURLException e) {
            return ValidationResult.invalid("Malformed URL: " + e.getMessage());
        }
    }

    /**
     * What makes a parsed URL unfit to fetch.
     *
     * @return the reason, or {@code null} when it has an http(s) protocol and a host with a domain
     */
    private static String problemWith(URI uri) {
        String scheme = uri.getScheme();
        if (scheme == null) {
            return "URL must have a protocol (http:// or https://)";
        }
        if (!scheme.equals("http") && !scheme.equals("https")) {
            return "URL must use http or https protocol";
        }
        String host = uri.getHost();
        if (host == null || host.isEmpty()) {
            return "URL must have a valid host";
        }
        if (!host.contains(".") || host.startsWith(".") || host.endsWith(".")) {
            return "URL must have a valid domain name";
        }
        return null;
    }

    /**
     * Normalizes a URL string by adding protocol if missing, fixing common typos, etc.
     *
     * @param urlString The URL string to normalize
     * @return The normalized URL string
     */
    public static String normalizeURL(String urlString) {
        if (urlString == null || urlString.trim().isEmpty()) {
            return "";
        }
        String url = withProtocol(urlString.trim());
        return withoutApiFragment(withoutTrailingSlashes(url));
    }

    /** The URL with a misspelt protocol corrected, or https added when it has none and looks like a host. */
    private static String withProtocol(String url) {
        if (URL_TYPO.matcher(url).matches()) {
            return HTTPS + url.substring(url.indexOf("//") + 2);
        }
        boolean hasProtocol = url.startsWith("http://") || url.startsWith(HTTPS);
        if (!hasProtocol && URL_WITHOUT_PROTOCOL.matcher(url).matches()) {
            return HTTPS + url;
        }
        return url;
    }

    /** The URL without trailing slashes, leaving a bare {@code http://} or {@code https://} whole. */
    private static String withoutTrailingSlashes(String url) {
        int end = url.length();
        while (end >= SHORTEST_TRIMMABLE_LENGTH && url.charAt(end - 1) == '/') {
            end--;
        }
        return url.substring(0, end);
    }

    /** An API address without its fragment, which an API call never means to send. */
    private static String withoutApiFragment(String url) {
        boolean isApi = url.contains("/api/") || url.contains("/v1/") || url.contains("/v2/");
        if (url.contains("#") && isApi) {
            return url.substring(0, url.indexOf("#"));
        }
        return url;
    }

    /**
     * Checks if a URL string is a placeholder URL.
     *
     * @param urlString The URL string to check
     * @return true if the URL is a placeholder, false otherwise
     */
    public static boolean isPlaceholderURL(String urlString) {
        if (urlString == null || urlString.trim().isEmpty()) {
            return false;
        }
        String url = urlString.toLowerCase();
        return PLACEHOLDER_URL.matcher(url).find() ||
               url.contains("example") && url.contains("domain") ||
               url.contains("placeholder") ||
               mentionsYourSite(url);
    }

    private static boolean mentionsYourSite(String url) {
        return url.contains("yoursite") || url.contains("your-site") || url.contains("your_site");
    }

    /**
     * Attempts to substitute a placeholder URL with a real URL.
     *
     * @param urlString The placeholder URL string
     * @return A suggested real URL or the original URL if no substitution is found
     */
    public static String substitutePlaceholderURL(String urlString) {
        if (!isPlaceholderURL(urlString)) {
            return urlString;
        }
        String url = urlString.toLowerCase();
        if (url.contains("example.com")) {
            return url.replace("example.com", "mozilla.org");
        }
        if (url.contains("placeholder")) {
            return "https://www.wikipedia.org";
        }
        if (mentionsYourSite(url)) {
            return "https://www.github.com";
        }
        return "https://www.google.com";
    }

    /**
     * Represents the result of URL validation: valid, or refused for a reason.
     *
     * <p>Immutable.</p>
     */
    public static final class ValidationResult {
        private static final ValidationResult VALID = new ValidationResult(null);

        /** Why the URL was refused, or {@code null} when it was not. */
        private final String problem;

        private ValidationResult(String problem) {
            this.problem = problem;
        }

        private static ValidationResult invalid(String problem) {
            return new ValidationResult(problem);
        }

        /** @return whether the URL can be fetched */
        public boolean isValid() {
            return problem == null;
        }

        /** @return why the URL was refused, or {@code "Valid URL"} when it was not */
        public String getMessage() {
            return problem == null ? "Valid URL" : problem;
        }
    }
}
