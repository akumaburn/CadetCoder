package com.eonmux.cadetcoder.net;

import com.eonmux.cadetcoder.ai.request.PromptData;
import com.eonmux.cadetcoder.ai.request.PromptImage;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * The {@code messages} array a Chat Completions request carries.
 *
 * <h2>Why no chat template is applied</h2>
 *
 * <p>On this protocol the roles are the template. The server reads {@code system} and {@code user}
 * and renders them with the control tokens the model was trained on, which is the one rendering
 * that can be right: OpenAI knows its own models, and llama-server reads the template out of the
 * GGUF it loaded.</p>
 *
 * <p>A chat template belongs to a wire that sends one string and no roles, and there is no such
 * wire here -- all three of these backends post a {@code messages} array. Rendering
 * {@code ai.chatTemplate}, which defaults to {@code chatml}, into a single {@code user} message
 * would send every request as one message reading
 * {@code <|im_start|>system ... <|im_end|><|im_start|>user ... }. The model would be handed its own
 * control tokens as literal text, the system prompt would arrive with the user's role, and the
 * server would then template the whole thing a second time.</p>
 *
 * <p>It would also break the one request that cannot hide it. Collapsed to a single message, an
 * attached image makes that message's content a parts array -- so the first message's content is
 * an array, and a provider that joins message contents as strings answers
 * {@code sequence item 0: expected str instance, list found} and refuses the request.</p>
 *
 * <h2>Why both backends build it here</h2>
 *
 * <p>Two classes post to {@code /v1/chat/completions}: {@link OpenAICompatibleBackend}, which every
 * connector-configured provider goes through, and {@link OpenAIBackend}, which the legacy
 * {@code APIClient} uses when no connector is configured. A message shape each lets them drift --
 * one built by hand cannot carry an image and escapes in its own way. One implementation means an
 * addition to the protocol reaches both.</p>
 *
 * <h2>The shape an image takes</h2>
 *
 * <p>A message whose content is a plain string cannot hold one, so an image turns the content into
 * an array of parts: one {@code image_url} part per image, then the text. {@code image_url} is an
 * object with a {@code url}, not a bare string -- the bare string belongs to the newer Responses
 * API, which is a different endpoint. The URL is a {@code data:} URL because the file is on this
 * machine, and a link to it is a link the provider cannot follow.</p>
 *
 * <h2>Why the pictures come before the question</h2>
 *
 * <p>Because they do on the other three wires, and a cache breakpoint means something. The text
 * part is where this protocol's breakpoint lives, and a breakpoint marks everything ahead of it, so
 * with the text first every image would sit outside the cached prefix and be paid for again on
 * every turn of a run -- images being the most expensive thing a request carries.
 * {@code AnthropicBackend} and {@code AmazonBedrockBackend} order the blocks this way deliberately,
 * and the opposite order here would lay the same conversation out two different ways depending on
 * which provider answers it. Anthropic's and Google's own guidance is also that a model reads a
 * picture better when the question about it follows.</p>
 *
 * <p>The optional {@code detail} field is left out. Omitting it means {@code auto}, which is what
 * would be asked for anyway, and these bodies also go to a long tail of OpenAI-compatible servers
 * that reject fields they do not recognise.</p>
 */
final class ChatCompletionMessages {

    /**
     * What stands in for an image's bytes in a logged copy of the body.
     *
     * <p>A logged request is redacted, measured and written to a file that outlives the session.
     * Several megabytes of base64 per image would be scanned by the redactor and kept on disk, for
     * a record nobody can read. The elision keeps the shape of the request intact, which is what
     * the log is for.</p>
     */
    private static final String ELIDED = "<image bytes elided>";

    private ChatCompletionMessages() {
    }


    /**
     * The messages to send.
     *
     * @param promptData the request
     * @param marker     how the request marks its cacheable prefixes
     * @param opening    where the system prompt's shared opening ends, asked only when it is marked
     * @return the {@code messages} array
     */
    static List<Map<String, Object>> of(PromptData promptData, InlineCacheMarker marker,
                                        SystemPromptOpening opening) {
        return build(promptData, marker, opening, PromptImage::dataUrl);
    }

    /**
     * The same messages, with each image's bytes replaced by a note.
     *
     * @param promptData the request
     * @param marker     how the request marks its cacheable prefixes
     * @param opening    where the system prompt's shared opening ends, asked only when it is marked
     * @return the {@code messages} array, safe to write to a log
     */
    static List<Map<String, Object>> elided(PromptData promptData, InlineCacheMarker marker,
                                            SystemPromptOpening opening) {
        return build(promptData, marker, opening,
                     image -> "data:" + image.mediaType() + ";base64," + ELIDED);
    }

    /**
     * @param promptData the request
     * @param marker     how the request marks its cacheable prefixes
     * @param opening    where the system prompt's shared opening ends
     * @param urlOf      how an image renders as a URL
     * @return the {@code messages} array
     */
    private static List<Map<String, Object>> build(PromptData promptData, InlineCacheMarker marker,
                                                   SystemPromptOpening opening,
                                                   Function<PromptImage, String> urlOf) {
        List<Map<String, Object>> messages = new ArrayList<>();
        String system = promptData.getSystemPrompt();
        if (system != null && !system.isEmpty()) {
            messages.add(marker == InlineCacheMarker.NONE ? plainMessage("system", system)
                                                          : markedSystem(system, marker, opening));
        }
        messages.add(userMessage(promptData, marker, urlOf));
        return messages;
    }

    /**
     * The user message, which is the only one an image can be attached to. Its text carries a
     * breakpoint only under {@code cache_control}, which marks every part; an OpenAI breakpoint
     * marks the shared opening alone.
     */
    private static Map<String, Object> userMessage(PromptData promptData, InlineCacheMarker marker,
                                                   Function<PromptImage, String> urlOf) {
        boolean           everyPart = marker == InlineCacheMarker.CACHE_CONTROL;
        String            content   = promptData.getUserPrompt();
        List<PromptImage> images    = promptData.getImages();
        if (images == null || images.isEmpty()) {
            return everyPart ? markedMessage("user", content) : plainMessage("user", content);
        }
        List<Map<String, Object>> parts = new ArrayList<>();
        for (PromptImage image : images) {
            Map<String, Object> part = new LinkedHashMap<>();
            part.put("type", "image_url");
            part.put("image_url", Map.of("url", urlOf.apply(image)));
            parts.add(part);
        }
        // A picture dropped on an empty prompt line is a whole request on its own -- "look at this"
        // with nothing typed after it. An empty text part is not how to say that: every one of
        // these endpoints rejects a content part whose text is the empty string, so the request
        // that carried only a picture was the one request that could never be sent.
        if (content != null && !content.isEmpty()) {
            parts.add(everyPart ? ephemeral(textPart(content)) : textPart(content));
        }
        Map<String, Object> msg = new LinkedHashMap<>();
        msg.put("role", "user");
        msg.put("content", parts);
        return msg;
    }

    /**
     * The system message, marked.
     *
     * <p>Cut in two when the prompt opens with the opening every loop shares, so a marker at its end
     * lets a request from another loop read it from the cache. With {@code cache_control} both parts
     * are marked. With an OpenAI breakpoint only the opening is, and a prompt without the opening
     * stays a plain string, because the provider marks the end of the latest message itself.</p>
     */
    private static Map<String, Object> markedSystem(String system, InlineCacheMarker marker,
                                                    SystemPromptOpening opening) {
        List<String> pieces = opening.split(system);
        if (marker == InlineCacheMarker.OPENING_BREAKPOINT && pieces.size() == 1) {
            return plainMessage("system", system);
        }
        List<Map<String, Object>> parts = new ArrayList<>();
        for (int i = 0; i < pieces.size(); i++) {
            if (marker == InlineCacheMarker.CACHE_CONTROL) {
                parts.add(ephemeral(textPart(pieces.get(i))));
            } else if (i == 0) {
                Map<String, Object> openingPart = textPart(pieces.get(i));
                openingPart.put("prompt_cache_breakpoint", Map.of("mode", "explicit"));
                parts.add(openingPart);
            } else {
                parts.add(textPart(pieces.get(i)));
            }
        }
        Map<String, Object> msg = new LinkedHashMap<>();
        msg.put("role", "system");
        msg.put("content", parts);
        return msg;
    }

    /** One message, with its content as a plain string. */
    private static Map<String, Object> plainMessage(String role, String content) {
        Map<String, Object> msg = new LinkedHashMap<>();
        msg.put("role", role);
        msg.put("content", content == null ? "" : content);
        return msg;
    }

    /** One message, with its content as a single text part carrying an ephemeral breakpoint. */
    private static Map<String, Object> markedMessage(String role, String content) {
        Map<String, Object> msg = new LinkedHashMap<>();
        msg.put("role", role);
        msg.put("content", List.of(ephemeral(textPart(content))));
        return msg;
    }

    /** A text part. */
    private static Map<String, Object> textPart(String content) {
        Map<String, Object> part = new LinkedHashMap<>();
        part.put("type", "text");
        part.put("text", content == null ? "" : content);
        return part;
    }

    /** The same part, carrying an ephemeral cache breakpoint. */
    private static Map<String, Object> ephemeral(Map<String, Object> part) {
        part.put("cache_control", Map.of("type", "ephemeral"));
        return part;
    }
}
