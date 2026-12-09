package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.config.Configuration;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

/**
 * The configuration as the settings a person reads and types back: {@code section.property}
 * names with one-line values, secrets already masked.
 *
 * <p>Built from a copy of the live {@link Configuration}, so redaction never touches the
 * configuration itself or the file it is saved to. Immutable once built.</p>
 */
final class SettingsTree {

    /** The heading of the top-level values that belong to no section. */
    static final String UNSECTIONED_TITLE = "paths";

    /** One setting as it is shown. */
    record Setting(String name, String value) {
    }

    /** One heading of the listing and the settings under it. */
    record Section(String title, List<Setting> settings) {
        Section {
            settings = List.copyOf(settings);
        }
    }

    private final JsonNode root;

    private SettingsTree(JsonNode root) {
        this.root = root;
    }

    /**
     * Reads the configuration into a tree with every secret masked.
     *
     * @param config the live configuration
     * @return its settings
     * @throws IllegalArgumentException when the configuration cannot be serialised
     */
    static SettingsTree redacted(Configuration config) {
        return redacted((JsonNode) new ObjectMapper().valueToTree(config));
    }

    /**
     * Reads a serialised configuration, masking every secret in it.
     *
     * @param root the configuration as a tree; its secrets are masked in place
     * @return its settings
     */
    static SettingsTree redacted(JsonNode root) {
        SecretNames.redact(root);
        return new SettingsTree(root);
    }

    /**
     * The settings grouped as they are listed: each section in order, sections with nothing in them
     * left out, and the top-level values that belong to no section gathered last.
     *
     * @return the sections, never {@code null}
     */
    List<Section> sections() {
        List<Section> sections   = new ArrayList<>();
        List<Setting> unsectioned = new ArrayList<>();
        for (String name : fieldNames(root)) {
            JsonNode node = root.get(name);
            if (node == null || !node.isObject()) {
                unsectioned.add(new Setting(name, render(node)));
                continue;
            }
            List<Setting> settings = new ArrayList<>();
            flatten(name, node, settings);
            if (!settings.isEmpty()) {
                sections.add(new Section(name, settings));
            }
        }
        if (!unsectioned.isEmpty()) {
            sections.add(new Section(UNSECTIONED_TITLE, unsectioned));
        }
        return Collections.unmodifiableList(sections);
    }

    /**
     * Every setting in the tree, sections flattened into dotted names, in document order.
     *
     * @return the settings, never {@code null}
     */
    List<Setting> all() {
        List<Setting> all = new ArrayList<>();
        for (String name : fieldNames(root)) {
            JsonNode node = root.get(name);
            if (node != null && node.isObject()) {
                flatten(name, node, all);
            } else {
                all.add(new Setting(name, render(node)));
            }
        }
        return Collections.unmodifiableList(all);
    }

    /**
     * The setting of that name, compared without regard to case.
     *
     * @param name the setting as it is typed
     * @return the setting, or empty when nothing is called that
     */
    Optional<Setting> find(String name) {
        return all().stream().filter(setting -> setting.name().equalsIgnoreCase(name)).findFirst();
    }

    /** Collects {@code prefix.leaf -> value} pairs, descending into nested objects. */
    private static void flatten(String prefix, JsonNode node, List<Setting> into) {
        for (String name : fieldNames(node)) {
            JsonNode child = node.get(name);
            String   key   = prefix + "." + name;
            if (child != null && child.isObject() && !child.isEmpty()) {
                flatten(key, child, into);
            } else {
                into.add(new Setting(key, render(child)));
            }
        }
    }

    /**
     * A value as one line: arrays comma-separated, an empty container named rather than shown.
     *
     * @param value the node, which may be {@code null}
     * @return the line
     */
    static String render(JsonNode value) {
        if (value == null || value.isNull()) {
            return "(unset)";
        }
        if (value.isArray()) {
            return renderArray(value);
        }
        if (value.isObject()) {
            return "(none)";
        }
        String text = value.asText();
        return text.isEmpty() ? "(unset)" : text;
    }

    private static String renderArray(JsonNode array) {
        if (array.isEmpty()) {
            return "(none)";
        }
        List<String> parts = new ArrayList<>();
        for (JsonNode item : array) {
            parts.add(item.asText());
        }
        return String.join(", ", parts);
    }

    private static List<String> fieldNames(JsonNode node) {
        List<String> names = new ArrayList<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }
}
