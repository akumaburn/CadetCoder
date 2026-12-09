package com.eonmux.cadetcoder.ai.providers;

import java.util.Map;

/**
 * The per-provider options a user configured for a connector, read by name.
 *
 * <p>The options are a free-form map in the configuration file ({@code baseURL}, {@code region},
 * {@code resourceName}, {@code apiVersion}, {@code accountId}, {@code gatewayId}), and most of
 * them mean something to one provider alone. Reading them here keeps each key, its fallback and
 * the provider it belongs to in one place, rather than spread through backend assembly.</p>
 *
 * <p>Immutable.</p>
 */
final class ConnectorOptions {

    private final Map<String, String> options;

    private ConnectorOptions(Map<String, String> options) {
        this.options = options;
    }

    /**
     * @param options the options as configured; {@code null} when none were
     * @return the options, read by name
     */
    static ConnectorOptions of(Map<String, String> options) {
        return new ConnectorOptions(options != null ? options : Map.of());
    }

    /**
     * The endpoint to call: the one the user set, else the first of the fallbacks that names one.
     *
     * @param forProtocol the connector's endpoint for the protocol being spoken, or {@code null}
     * @param byDefault   the connector's default endpoint, or {@code null}
     * @return the endpoint, or {@code null} when nothing names one
     */
    String baseUrlOr(String forProtocol, String byDefault) {
        return firstNonBlank(options.get("baseURL"), forProtocol, byDefault);
    }

    /** @return the AWS region a Bedrock request is signed for */
    String bedrockRegion() {
        return firstNonBlank(options.get("region"), System.getenv("AWS_REGION"), "us-east-1");
    }

    /**
     * The endpoint of an OpenAI Chat Completions connector whose address is built from its options.
     *
     * <p>Azure needs its resource name. Both Cloudflare connectors need the account id, and the
     * gateway its gateway id as well. With the ids defaulted to "" the gateway's address came out as
     * {@code https://gateway.ai.cloudflare.com/v1///compat}, which is not blank -- so the backend
     * called itself available, the run announced the connector, and every request 404'd. A provider
     * that has not been told where it lives is not configured, and has to say so.</p>
     *
     * @param connectorId the connector being assembled
     * @param base        the endpoint resolved so far, which wins when it is not blank
     * @return the endpoint, or {@code base} when the options do not name one
     */
    String openAiChatBase(String connectorId, String base) {
        if (!isBlank(base) || connectorId == null) {
            return base;
        }
        String built = switch (connectorId) {
            case "azure" -> azureBase();
            case "cloudflare-ai-gateway" -> cloudflareGatewayBase();
            case "cloudflare-workers-ai" -> cloudflareWorkersBase();
            default -> null;
        };
        return built != null ? built : base;
    }

    /**
     * The query parameters an OpenAI Chat Completions connector adds to every request.
     *
     * <p>"v1" is the api-version OpenAI's current client generation sends and the one opencode's
     * Azure connector defaults to; the older calendar versions answer on the previous
     * deployment-shaped paths.</p>
     *
     * @param connectorId the connector being assembled
     * @return the parameters, empty for every connector but Azure
     */
    Map<String, String> openAiChatQuery(String connectorId) {
        if ("azure".equals(connectorId)) {
            return Map.of("api-version", firstNonBlank(options.get("apiVersion"), "v1"));
        }
        return Map.of();
    }

    private String azureBase() {
        String resourceName = options.get("resourceName");
        return isBlank(resourceName) ? null : "https://" + resourceName + ".openai.azure.com/openai/v1";
    }

    private String cloudflareGatewayBase() {
        String account = cloudflareAccount();
        String gateway = firstNonBlank(options.get("gatewayId"), System.getenv("CLOUDFLARE_GATEWAY_ID"));
        if (isBlank(account) || isBlank(gateway)) {
            return null;
        }
        return "https://gateway.ai.cloudflare.com/v1/" + account + "/" + gateway + "/compat";
    }

    private String cloudflareWorkersBase() {
        String account = cloudflareAccount();
        return isBlank(account) ? null : "https://api.cloudflare.com/client/v4/accounts/" + account + "/ai/v1";
    }

    /**
     * The Cloudflare account id, from the configured option or the variable Cloudflare's own tools
     * export.
     *
     * <p>The connector is described as backed by the models.dev catalog, which names
     * {@code CLOUDFLARE_ACCOUNT_ID}; reading only the option meant a machine already set up for
     * Cloudflare still had to be told its own account id by hand.</p>
     *
     * @return the account id, or {@code null} when neither source has one
     */
    private String cloudflareAccount() {
        return firstNonBlank(options.get("accountId"), System.getenv("CLOUDFLARE_ACCOUNT_ID"));
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (!isBlank(v)) {
                return v;
            }
        }
        return null;
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
