package com.eonmux.cadetcoder.config;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What the user is told about keys in their configuration file that nothing reads: a key this build
 * used to have is told apart from one it never had.
 */
class KeysAconfigFileHasThatThisBuildDoesNotAreNamedTest {

    private static final Path FILE = Path.of("/home/someone/.cadet/config.json");

    private static List<String> warningsFor(String... keys) {
        return new ConfigFile.Loaded(new Configuration(), List.of(keys)).warnings(FILE);
    }

    @Test
    void aFileWhoseEveryKeyWasUnderstoodWarnsOfNothing() {
        assertThat(warningsFor()).isEmpty();
    }

    @Test
    void oneUnknownKeyIsNamedInTheSingular() {
        assertThat(warningsFor("ai.modle")).containsExactly(
                FILE + " contains 1 setting this build does not know: ai.modle. They are ignored; "
                + "everything else in the file is in effect.");
    }

    @Test
    void severalUnknownKeysAreNamedTogetherInFileOrder() {
        assertThat(warningsFor("ai.modle", "ui.colour")).containsExactly(
                FILE + " contains 2 settings this build does not know: ai.modle, ui.colour. They are "
                + "ignored; everything else in the file is in effect.");
    }

    @Test
    void aRetiredKeyIsToldWhatBecameOfItBeforeTheUnknownOnes() {
        List<String> warnings = warningsFor("ai.modle", "performance.cacheSize");

        assertThat(warnings).hasSize(2);
        assertThat(warnings.get(0))
                .startsWith(FILE + " still has performance.cacheSize, which is no longer a setting: ")
                .endsWith(". The line is ignored and can be deleted.");
        assertThat(warnings.get(1)).contains("1 setting this build does not know: ai.modle.");
    }
}
