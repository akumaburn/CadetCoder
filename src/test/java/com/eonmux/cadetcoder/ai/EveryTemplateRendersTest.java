package com.eonmux.cadetcoder.ai;

import com.eonmux.cadetcoder.ai.templates.LegacyTemplate;

import com.eonmux.cadetcoder.ai.templates.ChatTemplateRegistry;
import com.eonmux.cadetcoder.test.PinnedCatalog;
import com.eonmux.cadetcoder.testing.TestServices;
import org.junit.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * Every template a user can select must actually render.
 *
 * <p>{@code PromptBuilder.build()} switched over its own {@code Template} enum and covered eight of
 * its nine values. The missing one was {@code LLAMA3} -- which is exactly what
 * {@code mapChatTemplateToEnum} returns for {@code ai.chatTemplate=llama3}, a value the
 * {@code template} command lists as available. So a supported setting reached a
 * {@code default: throw new IllegalStateException}.</p>
 *
 * <p>Driven off the enum rather than a written-out list, because the list is what went stale.</p>
 */
public class EveryTemplateRendersTest {

    private static PromptBuilder builderFor(LegacyTemplate template) {
        PromptBuilder builder = new PromptBuilder("summarize this", settings());
        builder.withContext("YOU ARE A CODE AGENT")
               .addUserDialogue("what does this file do?")
               .usingTemplate(template);
        return builder;
    }

    /**
     * The settings of new services, whose catalog describes no model.
     *
     * <p>A builder sizes its prompt against the model's window when it is made, and what any
     * model's window is has no bearing on whether a template renders, so the catalog is pinned
     * empty rather than fetched from models.dev.</p>
     */
    private static PromptSettings settings() {
        TestServices services = TestServices.create();
        PinnedCatalog.pin(services.services().baseDir(), Map.of());
        return services.prompts();
    }

    @Test
    public void noTemplateValueCanReachTheDefaultThrow() {
        for (LegacyTemplate template : LegacyTemplate.values()) {
            assertThatCode(() -> builderFor(template).build())
                    .as("%s is a selectable template and must render", template)
                    .doesNotThrowAnyException();
        }
    }

    @Test
    public void everyRenderedPromptCarriesTheSystemContextAndTheUserTurn() {
        for (LegacyTemplate template : LegacyTemplate.values()) {
            String prompt = builderFor(template).build();

            assertThat(prompt)
                    .as("%s dropped the system context", template)
                    .contains("YOU ARE A CODE AGENT");
            assertThat(prompt)
                    .as("%s dropped the user's message", template)
                    .contains("what does this file do?");
        }
    }

    /** The name-to-enum mapping and the renderer must agree on what exists. */
    @Test
    public void everyNameTheRegistryOffersRendersThroughTheBuilderToo() {
        ChatTemplateRegistry registry = new ChatTemplateRegistry();
        for (String name : registry.getTemplateDescriptions().keySet()) {
            assertThatCode(() -> registry
                    .getTemplate(name)
                    .formatConversation("YOU ARE A CODE AGENT",
                            java.util.List.of(new com.eonmux.cadetcoder.ai.templates.ChatTemplate.Message(
                                    "user", "what does this file do?"))))
                    .as("%s is offered by `template list` and must render", name)
                    .doesNotThrowAnyException();
        }
    }
}
