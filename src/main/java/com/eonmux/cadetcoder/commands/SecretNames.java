package com.eonmux.cadetcoder.commands;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Which configuration names hold secrets, and how their values are kept off the screen.
 *
 * <p>Stateless; safe for use from any thread.</p>
 */
final class SecretNames {

    /** What a secret value is replaced with in a displayed tree. */
    static final String REDACTED = "***redacted***";

    private SecretNames() {
    }

    /**
     * Whether a config option or field name denotes a secret value that must be masked. Matches on
     * the leaf segment (after the last '.') so {@code ai.apiKey} is treated as a secret while
     * {@code ai.maxTokens} — a numeric limit that merely contains the substring "token" — is not.
     *
     * @param name the option or field name, possibly dotted
     * @return whether its value is a secret
     */
    static boolean isSecretName(String name) {
        if (name == null) {
            return false;
        }
        String lower = name.toLowerCase(Locale.getDefault());
        String leaf  = lower.contains(".") ? lower.substring(lower.lastIndexOf('.') + 1) : lower;
        return leaf.contains("apikey") || leaf.contains("api_key")
                || leaf.endsWith("key")
                || leaf.contains("secret")
                || leaf.contains("password") || leaf.contains("passwd")
                || leaf.contains("credential")
                || leaf.equals("token") || leaf.endsWith("token") || leaf.endsWith("_token");
    }

    /**
     * A display-safe rendering of a config value: when the option name looks like a secret the
     * value is masked so it is never leaked to the console, scrollback or CI logs. Non-secret
     * values are returned as they are.
     *
     * @param option the option name
     * @param value  the value typed for it
     * @return the value, masked when the option is a secret
     */
    static String maskIfSecret(String option, String value) {
        if (option == null || value == null || value.isEmpty()) {
            return value;
        }
        return isSecretName(option) ? ConnectorCredentials.maskKey(value) : value;
    }

    /**
     * Masks, in place, every textual value in the tree that is a secret.
     *
     * <p>A textual leaf is a secret when its own field name looks like one, or when it sits beneath
     * a secret-named container. The second case matters for maps such as {@code ai.providerApiKeys},
     * whose entries are keyed by a non-secret provider id (e.g. "anthropic") but whose values are
     * real API keys: without it those values would be printed verbatim.</p>
     *
     * @param node the tree to redact; changed in place, which is the purpose of this method
     */
    static void redact(JsonNode node) {
        if (node == null) {
            return;
        }
        if (node.isObject()) {
            redactFields((ObjectNode) node);
        } else if (node.isArray()) {
            for (JsonNode child : node) {
                redact(child);
            }
        }
    }

    private static void redactFields(ObjectNode object) {
        for (String name : fieldNames(object)) {
            JsonNode child = object.get(name);
            if (!isSecretName(name)) {
                redact(child);
            } else if (isMaskableText(child)) {
                object.put(name, REDACTED);
            } else {
                maskEveryText(child);
            }
        }
    }

    /** Masks every textual field beneath a secret-named container, whatever its own name. */
    private static void maskEveryText(JsonNode node) {
        if (node == null) {
            return;
        }
        if (node.isObject()) {
            ObjectNode object = (ObjectNode) node;
            for (String name : fieldNames(object)) {
                JsonNode child = object.get(name);
                if (isMaskableText(child)) {
                    object.put(name, REDACTED);
                } else {
                    maskEveryText(child);
                }
            }
        } else if (node.isArray()) {
            for (JsonNode child : node) {
                maskEveryText(child);
            }
        }
    }

    private static boolean isMaskableText(JsonNode node) {
        return node != null && node.isTextual() && !node.asText().isEmpty();
    }

    private static List<String> fieldNames(JsonNode node) {
        List<String> names = new ArrayList<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }
}
