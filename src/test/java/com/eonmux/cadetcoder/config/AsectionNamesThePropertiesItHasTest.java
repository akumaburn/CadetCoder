package com.eonmux.cadetcoder.config;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A section of the configuration applies the properties in its table, and refuses any other by
 * naming the ones it has, in the order the table holds them.
 */
class AsectionNamesThePropertiesItHasTest {

    private final List<String> applied = new ArrayList<>();

    private SectionSettings.Builder<ContextConfig> context() {
        return SectionSettings.section("context", Configuration::getContext)
                .property("maxFiles", (section, property, value) -> applied.add(property + "=" + value))
                .property("priorityFiles", (section, property, value) -> applied.add(property + "=" + value));
    }

    @Test
    void aPropertyInTheTableIsApplied() {
        SectionSettings<ContextConfig> section = context().build();

        section.apply(new Configuration(), "maxFiles", "4");

        assertThat(applied).containsExactly("maxFiles=4");
    }

    @Test
    void aPropertyTypedInAnotherCaseIsTheOneTheSectionHas() {
        SectionSettings<ContextConfig> section = context().build();

        section.apply(new Configuration(), "MAXFILES", "4");

        assertThat(applied).containsExactly("MAXFILES=4");
    }

    @Test
    void aPropertyTheSectionDoesNotHaveIsRefusedWithTheOnesItHasInTableOrder() {
        SectionSettings<ContextConfig> section = context().build();

        assertThatThrownBy(() -> section.apply(new Configuration(), "maxFilez", "4"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Unknown property context.maxFilez. Valid context properties: "
                            + "maxFiles, priorityFiles.");
        assertThat(applied).isEmpty();
    }

    @Test
    void familiesAreListedAfterThePropertiesTheLastWithAnd() {
        SectionSettings<ContextConfig> section = context()
                .family("first.", "first.<key>", (s, p, v) -> applied.add(p))
                .family("second.", "second.<key>", (s, p, v) -> applied.add(p))
                .build();

        assertThatThrownBy(() -> section.apply(new Configuration(), "third", "x"))
                .hasMessage("Unknown property context.third. Valid context properties: "
                            + "maxFiles, priorityFiles; first.<key>; and second.<key>.");
    }

    @Test
    void aMemberOfAFamilyIsAppliedWhateverTheCaseOfItsPrefix() {
        SectionSettings<ContextConfig> section = context()
                .family("first.", "first.<key>", (s, p, v) -> applied.add("family " + p + "=" + v))
                .build();

        section.apply(new Configuration(), "FIRST.anything", "x");

        assertThat(applied).containsExactly("family FIRST.anything=x");
    }

    @Test
    void aPropertyThisBuildUsedToHaveIsAnsweredWithWhatBecameOfIt() {
        SectionSettings<PerformanceConfig> section =
                SectionSettings.section("performance", Configuration::getPerformance)
                               .property("threads", (s, p, v) -> applied.add(p))
                               .build();

        assertThatThrownBy(() -> section.apply(new Configuration(), "cacheSize", "10"))
                .hasMessageStartingWith("performance.cacheSize is no longer a setting: there was no cache");
    }

    @Test
    void theSectionIsNamedAsASettingNamesIt() {
        assertThat(context().build().name()).isEqualTo("context");
    }
}
