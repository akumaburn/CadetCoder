package com.eonmux.cadetcoder.context;

import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.config.IndexingConfig;
import com.eonmux.cadetcoder.testing.TestServices;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Field;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * "The index had to be rebuilt" is said about the run that rebuilt it, once.
 *
 * <p><b>The defect</b>: the flag was set when a stale index was discarded and never put back. The
 * engine lives for the whole process, so every later {@code index} repeated "the existing index
 * could not be read and has been rebuilt from scratch" -- about a run that had read a perfectly good
 * index and discarded nothing.</p>
 */
class AnoticeIsGivenOnceAboutTheRunItDescribesTest {

    @TempDir
    Path directory;

    private final OpenedEngines engines = new OpenedEngines();

    @AfterEach
    void tearDown() {
        engines.close();
    }

    private ContextEngine anEngine() throws Exception {
        Configuration config = TestServices.create(directory.resolve("home")).settings();
        IndexingConfig indexing = config.getIndexing();
        indexing.setEnabled(false);
        indexing.setIndexLocation(directory.resolve("index").toString());

        return engines.open(config);
    }

    private static void sayItWasRebuilt(ContextEngine engine) throws Exception {
        Field flag = ContextEngine.class.getDeclaredField("indexRebuilt");
        flag.setAccessible(true);
        flag.set(engine, true);
    }

    @Test
    void theRunThatRebuiltItIsToldAndTheNextOneIsNot() throws Exception {
        ContextEngine engine = anEngine();
        sayItWasRebuilt(engine);

        assertThat(engine.wasIndexRebuilt())
                .as("this run discarded a stale index")
                .isTrue();
        assertThat(engine.wasIndexRebuilt())
                .as("the next one did not, and must not be told it did")
                .isFalse();
        assertThat(engine.wasIndexRebuilt()).isFalse();
    }

    @Test
    void arunThatRebuiltNothingIsToldNothing() throws Exception {
        assertThat(anEngine().wasIndexRebuilt()).isFalse();
    }
}
