package com.eonmux.cadetcoder.ai.catalog;

import com.eonmux.cadetcoder.logging.CadetLogger;
import com.eonmux.cadetcoder.net.BoundedHttp;
import com.eonmux.cadetcoder.net.HttpRequests;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Where the models.dev catalog is read from, in the order opencode reads it:
 *
 * <ol>
 *   <li>the on-disk cache under {@code <baseDir>/cache/models.json} when still fresh;</li>
 *   <li>a live fetch from {@code https://models.dev/api.json}, written back to the disk cache;</li>
 *   <li>a stale disk cache if the fetch fails;</li>
 *   <li>a snapshot bundled in the jar as a last-resort offline fallback.</li>
 * </ol>
 *
 * <p>Stateless and thread-safe; {@link ModelCatalog} keeps what was loaded.</p>
 */
final class CatalogSources {

    private static final CadetLogger LOG = CadetLogger.getLogger(CatalogSources.class);

    static final String DEFAULT_SOURCE_URL = "https://models.dev/api.json";
    static final String BUNDLED_SNAPSHOT   = "/catalog/models-dev-snapshot.json";

    private static final Duration CACHE_TTL     = Duration.ofHours(12);
    private static final Duration FETCH_TIMEOUT = Duration.ofSeconds(15);
    private static final String   USER_AGENT    = "CadetCoder/1.0 (+models.dev)";

    /**
     * Ceiling for the models.dev catalog fetch, body included.
     *
     * <p>The request timeout above it bounds the wait for HEADERS only, so without this a fetch
     * that stops mid-body blocks the caller forever. The catalog is large, so this is well above
     * the header timeout.</p>
     */
    private static final int FETCH_DEADLINE_SECONDS = 60;

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final TypeReference<LinkedHashMap<String, ModelsDevProvider>> CATALOG_TYPE =
            new TypeReference<>() {};

    private CatalogSources() {
    }

    /**
     * Loads the catalog, using the disk cache without asking models.dev while it is fresh.
     *
     * @param baseDir the configured base directory, which holds the disk cache
     * @param clock   what the disk cache's age is judged against
     * @return the catalog keyed by provider id, unmodifiable; empty when no source could be read
     */
    static Map<String, ModelsDevProvider> load(Path baseDir, Clock clock) {
        Optional<Path> cacheFile = cacheFile(baseDir);
        Optional<Map<String, ModelsDevProvider>> fresh =
                cacheFile.filter(file -> isFresh(file, clock))
                         .flatMap(CatalogSources::readFile)
                         .flatMap(json -> parse(json, "disk cache"));
        return fresh.orElseGet(() -> fetchingFirst(cacheFile.orElse(null)));
    }

    /**
     * Loads the catalog from models.dev, falling back to the cached and bundled copies.
     *
     * @param baseDir the configured base directory, which holds the disk cache
     * @return the catalog keyed by provider id, unmodifiable; empty when no source could be read
     */
    static Map<String, ModelsDevProvider> loadFetchingFirst(Path baseDir) {
        return fetchingFirst(cacheFile(baseDir).orElse(null));
    }

    /** @param cacheFile the disk cache, or {@code null} when there is no usable location for one */
    private static Map<String, ModelsDevProvider> fetchingFirst(Path cacheFile) {
        Optional<Map<String, ModelsDevProvider>> loaded = fetchAndCache(cacheFile)
                .or(() -> Optional.ofNullable(cacheFile).filter(Files::exists)
                                   .flatMap(CatalogSources::readFile)
                                   .flatMap(json -> parse(json, "stale disk cache")))
                .or(() -> readBundledSnapshot().flatMap(json -> parse(json, "bundled snapshot")));
        if (loaded.isPresent()) {
            return loaded.get();
        }
        LOG.warn("Model catalog could not be loaded from any source; returning empty catalog");
        return Collections.emptyMap();
    }

    /**
     * Fetches the catalog, writing it back to disk only once it has parsed.
     *
     * @param cacheFile the disk cache, or {@code null} when there is no usable location for one
     */
    private static Optional<Map<String, ModelsDevProvider>> fetchAndCache(Path cacheFile) {
        Optional<String> fetched = fetch();
        Optional<Map<String, ModelsDevProvider>> parsed =
                fetched.flatMap(json -> parse(json, "models.dev"));
        if (parsed.isPresent() && cacheFile != null) {
            writeCache(cacheFile, fetched.get());
        }
        return parsed;
    }

    /**
     * @param json   the catalog as models.dev publishes it
     * @param source where it came from, for the log
     * @return the catalog, or empty when the text is blank or not a catalog
     */
    static Optional<Map<String, ModelsDevProvider>> parse(String json, String source) {
        if (json == null || json.isBlank()) {
            return Optional.empty();
        }
        try {
            Map<String, ModelsDevProvider> map = MAPPER.readValue(json, CATALOG_TYPE);
            if (hasEmptyEntry(map)) {
                LOG.warn("Failed to parse model catalog from " + source + ": an entry is null");
                return Optional.empty();
            }
            backfillIds(map);
            LOG.info("Model catalog loaded from " + source + " (" + map.size() + " providers)");
            return Optional.of(Collections.unmodifiableMap(map));
        } catch (JsonProcessingException e) {
            LOG.warn("Failed to parse model catalog from " + source + ": " + e.getMessage());
            return Optional.empty();
        }
    }

    private static boolean hasEmptyEntry(Map<String, ModelsDevProvider> map) {
        return map.values().stream().anyMatch(provider -> provider == null
                || provider.getModels().containsValue(null));
    }

    /** models.dev keys providers and models by id; the ids are backfilled from the keys. */
    private static void backfillIds(Map<String, ModelsDevProvider> map) {
        map.forEach((providerId, provider) -> {
            if (provider.getId() == null) {
                provider.setId(providerId);
            }
            provider.getModels().forEach((modelId, model) -> {
                if (model.getId() == null) {
                    model.setId(modelId);
                }
            });
        });
    }

    private static Optional<String> fetch() {
        try {
            HttpRequest request = HttpRequests.to(URI.create(sourceUrl()))
                                              .timeout(FETCH_TIMEOUT)
                                              .header("User-Agent", USER_AGENT)
                                              .header("Accept", "application/json")
                                              .GET()
                                              .build();
            HttpResponse<String> response = BoundedHttp.send(ClientHolder.CLIENT, request, FETCH_DEADLINE_SECONDS);
            if (response.statusCode() == 200) {
                return Optional.ofNullable(response.body());
            }
            LOG.warn("models.dev fetch returned status " + response.statusCode());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            LOG.warn("models.dev fetch failed: " + e.getMessage());
        } catch (IOException | IllegalArgumentException e) {
            LOG.warn("models.dev fetch failed: " + e.getMessage());
        }
        return Optional.empty();
    }

    private static boolean isFresh(Path cacheFile, Clock clock) {
        if (!Files.exists(cacheFile)) {
            return false;
        }
        try {
            long age = clock.millis() - Files.getLastModifiedTime(cacheFile).toMillis();
            return age >= 0 && age < CACHE_TTL.toMillis();
        } catch (IOException unreadable) {
            return false;
        }
    }

    /** @return the file's text, or empty when it cannot be read, so the next source is tried */
    private static Optional<String> readFile(Path file) {
        try {
            return Optional.of(Files.readString(file, StandardCharsets.UTF_8));
        } catch (IOException unreadable) {
            return Optional.empty();
        }
    }

    private static void writeCache(Path cacheFile, String json) {
        try {
            Files.createDirectories(cacheFile.getParent());
            Path tmp = cacheFile.resolveSibling(cacheFile.getFileName() + ".tmp");
            Files.writeString(tmp, json, StandardCharsets.UTF_8);
            Files.move(tmp, cacheFile, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            LOG.warn("Failed to write model catalog cache: " + e.getMessage());
        }
    }

    private static Optional<String> readBundledSnapshot() {
        try (InputStream in = CatalogSources.class.getResourceAsStream(BUNDLED_SNAPSHOT)) {
            if (in == null) {
                return Optional.empty();
            }
            return Optional.of(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            LOG.warn("Failed to read bundled model snapshot: " + e.getMessage());
            return Optional.empty();
        }
    }

    private static String sourceUrl() {
        String env = System.getenv("CADET_MODELS_URL");
        if (env != null && !env.isBlank()) {
            return env.endsWith("/api.json") ? env : env + "/api.json";
        }
        return DEFAULT_SOURCE_URL;
    }

    /**
     * @param baseDir the configured base directory
     * @return the disk cache's location under it; empty when that is not a usable path, and the
     *         disk is then not used
     */
    private static Optional<Path> cacheFile(Path baseDir) {
        return pathOf(baseDir.toString(), "cache", "models.json");
    }

    private static Optional<Path> pathOf(String first, String... more) {
        try {
            return Optional.of(Paths.get(first, more));
        } catch (InvalidPathException unusable) {
            return Optional.empty();
        }
    }

    /** Holds the one client the catalog is fetched with, created the first time it is fetched. */
    private static final class ClientHolder {
        private static final HttpClient CLIENT = HttpClient.newBuilder()
                                                           .connectTimeout(Duration.ofSeconds(10))
                                                           .build();
    }
}
