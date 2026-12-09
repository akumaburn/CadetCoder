package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.ModelAccess;
import com.eonmux.cadetcoder.ai.PromptAttachments;
import com.eonmux.cadetcoder.ai.metrics.RequestMetricsRecorder;
import com.eonmux.cadetcoder.config.AiConfig;
import com.eonmux.cadetcoder.jobs.BackgroundWork;
import com.eonmux.cadetcoder.security.Safeguards;
import com.eonmux.cadetcoder.ui.ActiveThemes;

import java.nio.file.Path;
import java.util.Objects;

/**
 * What the interactive shell draws and keeps from the run's settings: where its history goes, the
 * theme it is drawn in, the permission mode it shows and cycles, the model its header names, and
 * the work going on beside the conversation, which its header counts and its panes show.
 *
 * <p>Immutable; the parts are as thread-safe as they say.</p>
 *
 * @param baseDir    the directory whose {@code logs} folder holds the history of typed lines
 * @param themes     the themes in force in the run
 * @param safeguards the security settings the banner describes, and the permission modes
 * @param model      the model: its settings, read on every frame for the header, and the
 *                   service whose requests the header times and whose next prompt carries the
 *                   pictures a typed line holds
 * @param background the session's timers, jobs and workers, which the header counts and the
 *                   console's panes show
 */
public record ShellSettings(Path baseDir, ActiveThemes themes, Safeguards safeguards,
                            ModelAccess model, BackgroundWork background) {

    /** Refuses a missing part, which the shell would otherwise find only while drawing. */
    public ShellSettings {
        Objects.requireNonNull(baseDir, "baseDir");
        Objects.requireNonNull(themes, "themes");
        Objects.requireNonNull(safeguards, "safeguards");
        Objects.requireNonNull(model, "model");
        Objects.requireNonNull(background, "background");
    }

    /** @return the pictures the model's next prompt carries, which a typed line attaches */
    public PromptAttachments attachments() {
        return model.completions().attachments();
    }

    /** @return the model settings, read on every frame for the header */
    public AiConfig ai() {
        return model.ai();
    }

    /** @return what the model's requests measured, which the header and the status line show */
    public RequestMetricsRecorder metrics() {
        return model.completions().metrics();
    }
}
