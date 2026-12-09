package com.eonmux.cadetcoder.commands;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SettingsTreeTest {

    private static SettingsTree tree(String json) throws Exception {
        return SettingsTree.redacted(new ObjectMapper().readTree(json));
    }

    @Test
    void nestedSectionsAreFlattenedIntoDottedNames() throws Exception {
        SettingsTree settings = tree("{\"ai\":{\"model\":\"gpt-4o\",\"limits\":{\"max\":5}}}");

        List<SettingsTree.Setting> all = settings.all();

        assertThat(all).containsExactly(new SettingsTree.Setting("ai.model", "gpt-4o"),
                                        new SettingsTree.Setting("ai.limits.max", "5"));
    }

    @Test
    void valuesOutsideAnySectionAreListedLastUnderPaths() throws Exception {
        SettingsTree settings = tree("{\"baseDir\":\"/home/x\",\"ai\":{\"model\":\"m\"},\"empty\":{}}");

        List<SettingsTree.Section> sections = settings.sections();

        assertThat(sections).extracting(SettingsTree.Section::title)
                            .containsExactly("ai", SettingsTree.UNSECTIONED_TITLE);
        assertThat(sections.get(1).settings())
                .containsExactly(new SettingsTree.Setting("baseDir", "/home/x"));
    }

    @Test
    void aSettingIsFoundWhateverTheCaseItIsTypedIn() throws Exception {
        SettingsTree settings = tree("{\"ai\":{\"model\":\"gpt-4o\"}}");

        assertThat(settings.find("AI.Model")).contains(new SettingsTree.Setting("ai.model", "gpt-4o"));
        assertThat(settings.find("ai.nothing")).isEmpty();
    }

    @Test
    void secretsAreMaskedBeforeTheyCanBeShown() throws Exception {
        SettingsTree settings = tree("{\"ai\":{\"apiKey\":\"sk-live\"}}");

        assertThat(settings.find("ai.apiKey")).map(SettingsTree.Setting::value)
                                              .contains(SecretNames.REDACTED);
    }

    @Test
    void eachKindOfValueIsRenderedOnOneLine() throws Exception {
        SettingsTree settings = tree("{\"s\":{\"list\":[\"a\",\"b\"],\"none\":[],\"blank\":\"\","
                                     + "\"unset\":null,\"obj\":{}}}");

        assertThat(settings.all()).containsExactly(
                new SettingsTree.Setting("s.list", "a, b"),
                new SettingsTree.Setting("s.none", "(none)"),
                new SettingsTree.Setting("s.blank", "(unset)"),
                new SettingsTree.Setting("s.unset", "(unset)"),
                new SettingsTree.Setting("s.obj", "(none)"));
    }
}
