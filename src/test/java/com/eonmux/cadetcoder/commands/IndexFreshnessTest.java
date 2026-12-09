package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.config.IndexingConfig;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;

public class IndexFreshnessTest {

    /** A zone that is not UTC, so a time written in any other zone is told apart. */
    private static final Clock TOKYO = Clock.fixed(Instant.EPOCH, ZoneId.of("Asia/Tokyo"));

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private IndexingConfig indexing;
    private TestOutputCapture            output;

    @Before
    public void setUp() {
        indexing = new Configuration().getIndexing();
        indexing.setEnabled(false);
        output   = new TestOutputCapture();
    }

    @After
    public void tearDown() {
        output.stopCapture();
    }

    @Test
    public void saysNothingWhenIndexingKeepsTheIndexCurrent() throws IOException {
        indexing.setEnabled(true);
        indexing.setIndexLocation(folder.newFolder("index").getPath());

        IndexFreshness.report(indexing, TOKYO);

        assertThat(output.getAllOutput()).isEmpty();
    }

    @Test
    public void saysWhenNoIndexHasBeenBuilt() {
        indexing.setIndexLocation(folder.getRoot().toPath().resolve("absent").toString());

        IndexFreshness.report(indexing, TOKYO);

        assertThat(output.getAllOutput()).contains("No index has been built, and automatic indexing is off");
    }

    @Test
    public void saysWhenTheIndexWasBuilt() throws IOException {
        Path index = folder.newFolder("index").toPath();
        Files.setLastModifiedTime(index, FileTime.from(Instant.parse("2026-03-01T09:00:00Z")));
        indexing.setIndexLocation(index.toString());

        IndexFreshness.report(indexing, TOKYO);

        assertThat(output.getAllOutput())
                .contains("these results are from the index built at 2026-03-01 18:00:00");
    }
}
