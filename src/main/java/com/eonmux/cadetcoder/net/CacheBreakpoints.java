package com.eonmux.cadetcoder.net;

/**
 * Whether a request marks where its cacheable prefixes end, on a wire with one way of marking them.
 *
 * <p>The Anthropic Messages API marks a block with {@code cache_control}, and Bedrock's Converse API
 * adds a {@code cachePoint} block after it; each wire has its one spelling, so the only question is
 * whether to place the marks. The Chat Completions wire has two spellings that mean different
 * things, and asks {@link InlineCacheMarker} instead.</p>
 */
enum CacheBreakpoints {

    /** Nothing is marked: the prompt is too small to be worth caching, or the model refuses marks. */
    NONE,

    /** The end of the system prompt, of the shared opening within it, and of the user turn. */
    PLACED
}
