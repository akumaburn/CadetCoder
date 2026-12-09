package com.eonmux.cadetcoder.config;

/**
 * When a long run's prompt is folded down to make room to continue.
 *
 * <p>Compaction rewrites the head of the prompt, which discards the provider-side cache the
 * append-only design earns — measured at a 90-96% shared prefix per turn. It is therefore
 * threshold-driven and rare rather than eager: the alternative is worse, because an over-length
 * prompt is a terminal 400 that loses the whole task.</p>
 */
public final class CompactionConfig {

    /**
     * The narrowest and widest share of the budget a threshold can usefully name.
     *
     * <p>Below the floor a run would fold its transcript on its first turn and every turn
     * after it, paying the cache cost each time; above the ceiling there is no share of the
     * budget left to describe.</p>
     */
    private static final double MIN_SHARE = 0.05;
    private static final double MAX_SHARE = 1.0;

    private boolean enabled          = true;
    private double  trigger          = 0.80;
    private double  target           = 0.45;
    private int     keepHeadEntries  = 6;
    private int     keepTailEntries  = 9;

    /** @return whether a run may fold its transcript to stay inside the window */
    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    /** @return the share of the input budget at which compaction happens */
    public double getTrigger() {
        return trigger;
    }

    /** @param trigger the share of the input budget at which a run folds its transcript */
    public void setTrigger(double trigger) {
        this.trigger = SettingCorrections.within(trigger, MIN_SHARE, MAX_SHARE);
    }

    /**
     * @return the share of the input budget compaction aims to get back down to; well below
     *         {@link #getTrigger()} so a run does not compact again a turn later
     */
    public double getTarget() {
        return target;
    }

    /** @param target the share of the input budget a fold aims to get back down to */
    public void setTarget(double target) {
        this.target = SettingCorrections.within(target, MIN_SHARE, MAX_SHARE);
    }

    /**
     * @return transcript entries kept verbatim at the front; caching matches a LEADING prefix,
     *         so keeping a head is what stops a compaction from discarding the cache entirely
     */
    public int getKeepHeadEntries() {
        return keepHeadEntries;
    }

    /** @param keepHeadEntries entries kept verbatim at the front; none is a valid answer */
    public void setKeepHeadEntries(int keepHeadEntries) {
        this.keepHeadEntries = SettingCorrections.atLeast(keepHeadEntries, 0);
    }

    /** @return transcript entries kept verbatim at the end, where the useful detail is */
    public int getKeepTailEntries() {
        return keepTailEntries;
    }

    /** @param keepTailEntries entries kept verbatim at the end, where the useful detail is */
    public void setKeepTailEntries(int keepTailEntries) {
        this.keepTailEntries = SettingCorrections.atLeast(keepTailEntries, 0);
    }
}
