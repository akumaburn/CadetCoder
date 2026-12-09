package com.eonmux.cadetcoder.build;

import com.eonmux.cadetcoder.logging.DebugLogger;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.DateTimeException;
import java.time.Instant;

/**
 * The answer the last start-up check kept, so the next start can read it without asking again.
 *
 * <p>Immutable and thread-safe; two processes writing at once leave one of their answers, and
 * either is as good as the other.</p>
 */
final class UpdateNoticeCache {

    private static final String FILE_NAME = "update-check.json";

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** Where the answer is kept, in the base directory. */
    private final Path path;

    /** @param baseDir the base directory, which holds the answer */
    UpdateNoticeCache(Path baseDir) {
        this.path = baseDir.resolve(FILE_NAME);
    }

    /**
     * The shape of a cached answer: the release, and when it was asked about.
     *
     * @param tag         the release's tag
     * @param commit      the commit the release was cut from
     * @param publishedAt when it was published
     * @param htmlUrl     the release's page on the repository
     * @param jarUrl      the release jar's download address
     * @param sha256Url   the checksum's address, or {@code null}
     * @param checkedAt   when the question was last asked
     */
    record Cached(String tag, String commit, Instant publishedAt, String htmlUrl,
                  String jarUrl, String sha256Url, Instant checkedAt) {

        /** @return the release the cache describes, or {@code null} when it describes too little */
        Release toRelease() {
            return tag == null || jarUrl == null || publishedAt == null
                   ? null
                   : new Release(tag, commit, publishedAt, htmlUrl, jarUrl, sha256Url);
        }
    }

    /**
     * The answer the last check kept, or {@code null} when there is none.
     *
     * <p>Read defensively the way every file this feature touches is: a cache that is missing,
     * half-written or shaped by another build is no answer, and no answer only means the next
     * start-up asks again.</p>
     */
    Cached read() {
        if (!Files.exists(path)) {
            return null;
        }
        try {
            JsonNode json = MAPPER.readTree(path.toFile());
            JsonNode tag  = json.path("tag");
            JsonNode when = json.path("checkedAt");
            if (!tag.isTextual() || tag.asText().isBlank() || !when.canConvertToLong()) {
                return null;
            }
            return new Cached(tag.asText(),
                              json.path("commit").asText(null),
                              ReleaseLookup.instant(json.path("publishedAt").asText(null)),
                              json.path("htmlUrl").asText(null),
                              json.path("jarUrl").asText(null),
                              json.path("sha256Url").asText(null),
                              Instant.ofEpochMilli(when.asLong()));
        } catch (IOException | DateTimeException unreadable) {
            return null;
        }
    }

    /**
     * Keeps a release as the answer the next start-up reads.
     *
     * @param release   what the check found
     * @param checkedAt when the check asked
     */
    void write(Release release, Instant checkedAt) {
        try {
            // The notice is the first thing in a run to touch the base directory, so the
            // directory it keeps its answer in may not exist yet. Its absence is not a failure
            // to write: create it the way every other component under baseDir creates its own.
            Files.createDirectories(path.getParent());
            MAPPER.writeValue(path.toFile(), documentOf(release, checkedAt));
        } catch (IOException unwritable) {
            // A cache that cannot be written costs the next start-up one network call, and the
            // user nothing.
            DebugLogger.getInstance().debug("UpdateCheck",
                    "Could not write the update-check cache: " + unwritable);
        }
    }

    private static ObjectNode documentOf(Release release, Instant checkedAt) {
        ObjectNode node = MAPPER.createObjectNode();
        node.put("checkedAt", checkedAt.toEpochMilli());
        node.put("tag", release.tag());
        if (release.commit() != null) {
            node.put("commit", release.commit());
        }
        if (release.publishedAt() != null) {
            node.put("publishedAt", release.publishedAt().toString());
        }
        node.put("jarUrl", release.jarUrl());
        if (release.htmlUrl() != null) {
            node.put("htmlUrl", release.htmlUrl());
        }
        if (release.sha256Url() != null) {
            node.put("sha256Url", release.sha256Url());
        }
        return node;
    }
}
