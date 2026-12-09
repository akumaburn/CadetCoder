package com.eonmux.cadetcoder.config;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * One section of the configuration as {@code cadet config} writes to it: the properties it holds,
 * and how a typed value is applied to each.
 *
 * <h2>Why a property that is not here is refused</h2>
 *
 * <p>{@code cadet config} prints the whole configuration, so every property it names is one the
 * user has been told is real. A property that fell through without a word would leave the caller
 * to save the file and report "Configuration updated: security.readOnlyMode = true" over a value
 * that was still false. Silently ignoring a setting is worst in {@code security}, where the failure
 * is somebody believing they have restricted the tool.</p>
 *
 * <p>The properties are listed to the user in the order they were added, so the list a refusal
 * prints is the table itself and cannot fall out of step with it.</p>
 *
 * <p>Immutable once built, and safe to share between threads.</p>
 *
 * @param <S> the section's settings class
 */
final class SectionSettings<S> {

    /**
     * Applies a typed value to one property of a section.
     *
     * @param <S> the section's settings class
     */
    @FunctionalInterface
    interface Property<S> {

        /**
         * @param section  the section to change
         * @param property the property's name as typed, for messages
         * @param value    the value as typed
         * @throws IllegalArgumentException if the value is not one the property can take
         */
        void apply(S section, String property, String value);
    }

    /**
     * Properties whose name continues with a key of the user's choosing, such as a provider.
     *
     * @param prefix  how the name begins, matched without regard to case
     * @param shownAs how the family is written when the section's properties are listed
     * @param setter  how a value is applied to a member of the family
     */
    private record Family<S>(String prefix, String shownAs, Property<S> setter) {

        boolean includes(String property) {
            return property.regionMatches(true, 0, prefix, 0, prefix.length());
        }
    }

    private final String                     name;
    private final Function<Configuration, S> locate;
    private final Map<String, Property<S>>   properties;
    private final List<Family<S>>            families;

    private SectionSettings(Builder<S> builder) {
        this.name       = builder.name;
        this.locate     = builder.locate;
        this.properties = Collections.unmodifiableMap(new LinkedHashMap<>(builder.properties));
        this.families   = List.copyOf(builder.families);
    }

    /**
     * Starts the table of a section.
     *
     * @param name   the section's name in a setting, such as {@code ai}
     * @param locate where the section is in a configuration
     * @param <S>    the section's settings class
     * @return a builder to add the section's properties to
     */
    static <S> Builder<S> section(String name, Function<Configuration, S> locate) {
        return new Builder<>(name, locate);
    }

    /** @return the section's name in a setting, such as {@code ai} */
    String name() {
        return name;
    }

    /**
     * Applies one property of this section.
     *
     * @param config   the configuration to change
     * @param property the property as typed
     * @param value    the value as typed
     * @throws IllegalArgumentException if the section has no such property, or the value does not
     *                                  fit it
     */
    void apply(Configuration config, String property, String value) {
        S section = locate.apply(config);
        for (Family<S> family : families) {
            if (family.includes(property)) {
                family.setter().apply(section, property, value);
                return;
            }
        }
        Property<S> setter = properties.get(SettingNames.canonical(section, property));
        if (setter == null) {
            throw SettingNames.unknown(name, property, listed());
        }
        setter.apply(section, property, value);
    }

    /** The section's properties as the user is shown them, the families last. */
    private String listed() {
        StringBuilder names = new StringBuilder(String.join(", ", properties.keySet()));
        for (int i = 0; i < families.size(); i++) {
            names.append(i == families.size() - 1 && i > 0 ? "; and " : "; ")
                 .append(families.get(i).shownAs());
        }
        return names.toString();
    }

    /**
     * Collects a section's properties in the order they are listed to the user.
     *
     * <p>Not thread-safe; a builder is used by one thread and then discarded.</p>
     *
     * @param <S> the section's settings class
     */
    static final class Builder<S> {
        private final String                     name;
        private final Function<Configuration, S> locate;
        private final Map<String, Property<S>>   properties = new LinkedHashMap<>();
        private final List<Family<S>>            families   = new ArrayList<>();

        private Builder(String name, Function<Configuration, S> locate) {
            this.name   = name;
            this.locate = locate;
        }

        /**
         * Adds a property.
         *
         * @param property its name, spelled as the section's field is
         * @param setter   how a typed value is applied to it
         * @return this builder
         */
        Builder<S> property(String property, Property<S> setter) {
            properties.put(property, setter);
            return this;
        }

        /**
         * Adds a family of properties whose name continues with a key.
         *
         * @param prefix  how the name begins, such as {@code providerOptions.}
         * @param shownAs how the family is listed to the user
         * @param setter  how a typed value is applied to a member of it
         * @return this builder
         */
        Builder<S> family(String prefix, String shownAs, Property<S> setter) {
            families.add(new Family<>(prefix, shownAs, setter));
            return this;
        }

        SectionSettings<S> build() {
            return new SectionSettings<>(this);
        }
    }
}
