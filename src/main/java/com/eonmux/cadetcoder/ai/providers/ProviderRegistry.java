package com.eonmux.cadetcoder.ai.providers;

import com.eonmux.cadetcoder.net.AuthScheme;
import com.eonmux.cadetcoder.net.ZaiPlatform;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Registry of first-class connectors, mirroring opencode's
 * {@code packages/llm/src/providers} set plus the popular OpenAI-compatible profiles.
 * The {@link com.eonmux.cadetcoder.ai.catalog.ModelCatalog} supplies the full model list
 * (144 providers); this registry supplies the connectors that know how to actually call a
 * provider's API.
 *
 * <p>Thread-safe: the connectors are registered while the instance is constructed and never
 * change after it is published. The program builds one for a run; every registry holds the same
 * connectors.</p>
 */
public final class ProviderRegistry {

    /** The session headers OpenCode's gateways read the conversation id from. */
    private static final List<String> OPENCODE_SESSION_HEADERS = List.of(
            "x-opencode-session", "x-opencode-session-id", "x-session-affinity", "X-Session-Id");

    private final Map<String, ProviderConnector> connectors = new LinkedHashMap<>();

    /** Registers every connector this tool knows how to call. */
    public ProviderRegistry() {
        registerBespokeProtocols();
        registerOpenAiAndItsResellers();
        registerOpenAiOnOtherClouds();
        registerOpenCodeGateways();
        registerCommandCode();
        registerOpenAiCompatibleProfiles();
        registerGlmPlatforms();

        // Local OpenAI-compatible servers (llama-server / LM Studio / Ollama).
        register(ProviderConnector.builder("local", "Local (OpenAI-compatible)")
                                  .baseUrl("http://localhost:8012/v1").auth(AuthScheme.NONE)
                                  .protocol(ConnectorProtocol.OPENAI_CHAT).build());
    }

    /**
     * @param id the connector's id
     * @return the connector, or {@code null} when no connector has that id
     */
    public ProviderConnector get(String id) {
        return id == null ? null : connectors.get(id);
    }

    /**
     * @param id the connector's id
     * @return whether a connector has that id
     */
    public boolean has(String id) {
        return id != null && connectors.containsKey(id);
    }

    /** @return every connector, in the order a listing shows them; read-only */
    public Collection<ProviderConnector> all() {
        return Collections.unmodifiableCollection(connectors.values());
    }

    private void register(ProviderConnector connector) {
        // Every id is lower case, so a provider named in any case is found by lower-casing the name;
        // see KeyedAiSettings, which files a setting under the id without a registry to ask.
        String id = connector.getId();
        if (!id.equals(id.toLowerCase(Locale.ROOT))) {
            throw new IllegalStateException("connector id '" + id + "' is not lower case");
        }
        connectors.put(id, connector);
    }

    /** A connector speaking OpenAI Chat Completions with a bearer key, the shape most share. */
    private static ProviderConnector.Builder openAiChat(String id, String name, String baseUrl,
                                                        String... env) {
        return ProviderConnector.builder(id, name).env(List.of(env)).baseUrl(baseUrl)
                                .auth(AuthScheme.BEARER).protocol(ConnectorProtocol.OPENAI_CHAT);
    }

    private void registerBespokeProtocols() {
        register(ProviderConnector.builder("anthropic", "Anthropic")
                                  .env(List.of("ANTHROPIC_API_KEY"))
                                  .baseUrl("https://api.anthropic.com/v1").auth(AuthScheme.X_API_KEY)
                                  .protocol(ConnectorProtocol.ANTHROPIC_MESSAGES).build());

        register(ProviderConnector.builder("google", "Google")
                                  .env(List.of("GEMINI_API_KEY", "GOOGLE_GENERATIVE_AI_API_KEY"))
                                  .baseUrl("https://generativelanguage.googleapis.com/v1beta")
                                  .auth(AuthScheme.X_GOOG_API_KEY)
                                  .protocol(ConnectorProtocol.GOOGLE_GENERATIVE_AI).build());

        register(ProviderConnector.builder("amazon-bedrock", "Amazon Bedrock")
                                  .env(List.of("AWS_BEARER_TOKEN_BEDROCK")).auth(AuthScheme.AWS_SIGV4)
                                  .protocol(ConnectorProtocol.BEDROCK_CONVERSE).build());
    }

    private void registerOpenAiAndItsResellers() {
        // store=false is the only retention control an OpenAI request carries, and it is not zero
        // retention: it keeps the exchange out of the storage the account can later read back, while
        // abuse-monitoring logs are kept for thirty days with no parameter that turns them off.
        // OpenAI's actual zero retention is arranged per organisation, not per request. It is sent
        // anyway because it is the one thing that is ours to ask; it is recorded as NO_STORAGE so
        // nothing downstream reports it as the promise the other two connectors can make.
        register(openAiChat("openai", "OpenAI", "https://api.openai.com/v1", "OPENAI_API_KEY")
                .retention(DataRetentionControl.body(DataRetentionControl.Promise.NO_STORAGE,
                                                     Map.of("store", false)))
                .build());

        // provider.zdr restricts routing to upstream endpoints that have agreed not to retain the
        // request; OpenRouter answers 404 when none of them serves the model. Deliberately not
        // data_collection=deny, which is a promise about training rather than retention -- asking
        // for the wrong one would report a guarantee that had not been given.
        register(openAiChat("openrouter", "OpenRouter", "https://openrouter.ai/api/v1",
                            "OPENROUTER_API_KEY")
                .headers(Map.of("HTTP-Referer", "https://github.com/EonMux/cadetcoder",
                                "X-Title", "CadetCoder"))
                .retention(DataRetentionControl.body(DataRetentionControl.Promise.ZERO_RETENTION,
                                                     Map.of("provider", Map.of("zdr", true))))
                .build());

        register(openAiChat("xai", "xAI", "https://api.x.ai/v1", "XAI_API_KEY").build());
    }

    /** OpenAI's models served from other companies' clouds, each with its own endpoint and key. */
    private void registerOpenAiOnOtherClouds() {
        register(ProviderConnector.builder("azure", "Azure OpenAI")
                                  .env(List.of("AZURE_OPENAI_API_KEY", "AZURE_API_KEY"))
                                  .auth(AuthScheme.API_KEY_HEADER)
                                  .protocol(ConnectorProtocol.OPENAI_CHAT).build());

        register(openAiChat("cloudflare-ai-gateway", "Cloudflare AI Gateway", null,
                            "CLOUDFLARE_API_TOKEN", "CF_AIG_TOKEN").build());

        register(openAiChat("cloudflare-workers-ai", "Cloudflare Workers AI", null,
                            "CLOUDFLARE_API_KEY", "CLOUDFLARE_WORKERS_AI_TOKEN").build());

        // GitHub Copilot: the bearer token is the short-lived Copilot token resolved via
        // the OAuth device flow; these editor headers are required by the API.
        register(openAiChat("github-copilot", "GitHub Copilot", "https://api.githubcopilot.com")
                .headers(Map.of("Editor-Version", "CadetCoder/1.0",
                                "Copilot-Integration-Id", "vscode-chat"))
                .build());
    }

    /**
     * OpenCode's gateways: opencode's hosted model gateways, "Zen" for the open catalog and "Go" for
     * its subscription plans.
     *
     * <p>Both authenticate any route with one key -- Bearer OPENCODE_API_KEY from
     * https://opencode.ai/console -- and partition their models by protocol across distinct paths:
     * the Chat Completions endpoint for most models, an Anthropic Messages endpoint for the Claude
     * (and a few Qwen/MiniMax) families, and a Google endpoint for Gemini. OpencodeGatewayWire
     * decides the path per model; the catalog at models.dev (providers "opencode" and "opencode-go")
     * describes the models.</p>
     *
     * <p>The client contract their gateway checks: every request names its conversation with a
     * stable session id, and names its client. A request without the session id is refused
     * outright with HTTP 400 MissingSessionID. OpenCode's own client sends the conversation id under
     * four names distinguished in its data model but carrying one value for a client with a single
     * conversation per run, as this tool has; those four ride on every completion and on the model
     * listing. x-opencode-client is the fixed client name; x-opencode-project OpenCode also sends,
     * but its value is OpenCode's own project id, which this tool does not have -- sending the
     * workspace path in its place would leak local paths to the gateway for no routing benefit, so
     * it is not sent.</p>
     */
    private void registerOpenCodeGateways() {
        register(openCodeGateway(OpencodeGatewayWire.GO_ID, "OpenCode Go",
                                 "https://opencode.ai/inference/go"));
        register(openCodeGateway(OpencodeGatewayWire.ZEN_ID, "OpenCode Zen",
                                 "https://opencode.ai/inference"));
    }

    /**
     * @param root the gateway's root, under which each protocol has a path of its own
     */
    private static ProviderConnector openCodeGateway(String id, String name, String root) {
        return openAiChat(id, name, root + "/openai/v1", "OPENCODE_API_KEY")
                .headers(Map.of("x-opencode-client", "cadet"))
                .build()
                .withModelWire(new OpencodeGatewayWire())
                .withProtocolBaseUrls(Map.of(
                        ConnectorProtocol.ANTHROPIC_MESSAGES, root + "/anthropic/v1",
                        ConnectorProtocol.GOOGLE_GENERATIVE_AI, root + "/google/v1beta"))
                .withSessionHeaders(OPENCODE_SESSION_HEADERS);
    }

    /**
     * Command Code's Provider API: one hosted gateway in front of the Anthropic, OpenAI, DeepSeek,
     * Qwen, GLM and Gemini families, reached with the same key that authenticates their CLI.
     *
     * <p>It publishes both wires at one root and partitions its models between them, which is what
     * CommandCodeWire exists to decide; OPENAI_CHAT is named here because it serves all but the
     * Claude models and is the wire {base}/models is read on. The catalog at models.dev carries no
     * entry for this provider, so its models are discovered from that endpoint by
     * ProviderModelListing.</p>
     *
     * <p>x-cmd-zdr makes the gateway refuse the request outright rather than route it to an
     * upstream that will not promise zero retention. Sent on both of its wires: the header is
     * documented against /chat/completions, and a promise that silently lapsed for the Claude
     * models would be worth less than no promise at all.</p>
     */
    private void registerCommandCode() {
        register(openAiChat("commandcode", "Command Code", "https://api.commandcode.ai/provider/v1",
                            "COMMAND_CODE_API_KEY", "CMD_API_KEY")
                .wire(new CommandCodeWire())
                .retention(DataRetentionControl.header(DataRetentionControl.Promise.ZERO_RETENTION,
                                                       "x-cmd-zdr", "1"))
                .build());
    }

    /** The popular OpenAI-compatible profiles of opencode's openai-compatible-profile.ts. */
    private void registerOpenAiCompatibleProfiles() {
        register(openAiChat("groq", "Groq", "https://api.groq.com/openai/v1", "GROQ_API_KEY").build());
        register(openAiChat("deepseek", "DeepSeek", "https://api.deepseek.com/v1",
                            "DEEPSEEK_API_KEY").build());
        register(openAiChat("cerebras", "Cerebras", "https://api.cerebras.ai/v1",
                            "CEREBRAS_API_KEY").build());
        register(openAiChat("fireworks-ai", "Fireworks AI", "https://api.fireworks.ai/inference/v1",
                            "FIREWORKS_API_KEY").build());
        register(openAiChat("togetherai", "Together AI", "https://api.together.xyz/v1",
                            "TOGETHER_API_KEY").build());
        register(openAiChat("baseten", "Baseten", "https://inference.baseten.co/v1",
                            "BASETEN_API_KEY").build());
        register(openAiChat("deepinfra", "DeepInfra", "https://api.deepinfra.com/v1/openai",
                            "DEEPINFRA_API_KEY").build());
        register(openAiChat("mistral", "Mistral", "https://api.mistral.ai/v1",
                            "MISTRAL_API_KEY").build());
        register(openAiChat("perplexity", "Perplexity", "https://api.perplexity.ai",
                            "PERPLEXITY_API_KEY").build());
    }

    /**
     * Z.ai and Zhipu AI: the GLM models, from the international and the mainland platform, each
     * billed either to the account balance or to a GLM Coding Plan.
     *
     * <p>See ZaiPlatform for why that makes four connectors. Both platforms read the key as a bearer
     * token. ZAI_API_KEY and ZHIPUAI_API_KEY are the names each platform's own SDK reads;
     * ZHIPU_API_KEY is the name the models.dev catalog gives for all four. Neither platform offers a
     * per-request retention control. Which GLM models a key may call depends on its plan, so the
     * list comes from the platform's /models, and every GLM entry in the catalog describes the
     * models; see ProviderConnector.listingModelsLive.</p>
     */
    private void registerGlmPlatforms() {
        registerGlm(ZaiPlatform.ZAI, "Z.AI", "https://api.z.ai/api/paas/v4", "ZAI_API_KEY");
        registerGlm(ZaiPlatform.ZAI_CODING_PLAN, "Z.AI Coding Plan",
                    "https://api.z.ai/api/coding/paas/v4", "ZAI_API_KEY");
        registerGlm(ZaiPlatform.ZHIPUAI, "Zhipu AI", "https://open.bigmodel.cn/api/paas/v4",
                    "ZHIPUAI_API_KEY");
        registerGlm(ZaiPlatform.ZHIPUAI_CODING_PLAN, "Zhipu AI Coding Plan",
                    "https://open.bigmodel.cn/api/coding/paas/v4", "ZHIPUAI_API_KEY");
    }

    /**
     * @param platformKey the variable the platform's own SDK reads the key from, tried before the
     *                    catalog's shared name
     */
    private void registerGlm(String id, String name, String baseUrl, String platformKey) {
        register(openAiChat(id, name, baseUrl, platformKey, "ZHIPU_API_KEY").build()
                .listingModelsLive(ZaiPlatform.catalogIdsBesides(id)));
    }
}
