package com.eonmux.cadetcoder.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The problems found while a configuration is opened are told even when opening then fails, so a
 * run that stops still says what was already known to be wrong.
 */
class WhatOpeningFoundIsToldEvenWhenOpeningFailsTest {

    @TempDir
    Path folder;

    /** Everything the store told, in order. */
    private static final class Heard implements Notices {
        private final List<String> said = new ArrayList<>();

        @Override
        public void success(String message) {
            said.add(message);
        }

        @Override
        public void warning(String message) {
            said.add(message);
        }

        @Override
        public void error(String message) {
            said.add(message);
        }
    }

    @Test
    void aWarningFoundBeforeOpeningFailedIsStillTold() throws Exception {
        Path file = folder.resolve("config.json");
        Files.writeString(file, "{\"ai\":{\"modle\":\"x\"},\"baseDir\":\"" + folder + "/a\\u0000b\"}");
        Heard heard = new Heard();

        assertThatThrownBy(() -> ConfigStore.openNamed(file, new CadetHome(folder.resolve("home")), heard))
                .isInstanceOf(IllegalArgumentException.class);

        assertThat(heard.said).anyMatch(message -> message.contains("ai.modle"));
    }
}
