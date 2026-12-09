package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.ContextWindow;
import com.eonmux.cadetcoder.ai.ModelDirectory;
import com.eonmux.cadetcoder.ai.catalog.ModelCatalog;
import com.eonmux.cadetcoder.ai.catalog.ModelsDevModel;
import com.eonmux.cadetcoder.ai.catalog.ProviderModelListing;
import com.eonmux.cadetcoder.ai.providers.ProviderRegistry;
import com.eonmux.cadetcoder.test.PinnedCatalog;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.testing.TestServices;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static com.eonmux.cadetcoder.test.PinnedCatalog.provider;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * What {@code models} says a connector offers, and how it says a model is chosen.
 *
 * <h2>Why the count cannot come from the catalogue alone</h2>
 *
 * <p>models.dev does not list every provider a user can reach, and a gateway is exactly the kind it
 * misses. The Models column read the catalogue alone, so Command Code -- seventy-one models, every
 * one of them printed by {@code models commandcode} -- appeared in the table as {@code 0}. A user
 * looking at the row for the provider they were actively talking to was told it served nothing.</p>
 *
 * <h2>Why a dash is not a zero</h2>
 *
 * <p>"No models" and "could not be asked" are opposite facts and the column had one spelling for
 * both. A connector that publishes its own list and did not answer prints a dash, and the table
 * says underneath what a dash means.</p>
 *
 * <h2>Why the guidance is checked</h2>
 *
 * <p>Six commands were listed across two run-on lines, in source order rather than the order anyone
 * uses them, and none of them said which one actually selects a model. A listing of seventy-one
 * model ids then ended with nothing on screen saying what to type next.</p>
 */
public class AconnectorIsCountedByWhatItWillActuallyListTest {

    /** A connector the catalogue does not carry, which is the whole point of the fallback. */
    private static final String SELF_LISTING = "commandcode";

    private TestOutputCapture    output;
    private ProviderModelListing listing;
    private ModelsCommand        models;

    @BeforeEach
    public void captureOutput() {
        TestServices     services  = TestServices.create();
        ProviderSettings providers = services.providers();
        listing = mock(ProviderModelListing.class);
        models  = new ModelsCommand(new ProviderSettings(
                providers.config(), providers.sessionId(),
                directory(services.services().baseDir(), listing), providers.completions()));
        output  = new TestOutputCapture();
        output.startCapture();
    }

    @AfterEach
    public void releaseOutput() {
        output.stopCapture();
    }

    /**
     * The connectors over a catalogue that carries Anthropic and not {@link #SELF_LISTING}, and
     * over the providers' own lists as the test stubs them.
     *
     * <p>The real catalogue comes from models.dev, and models.dev adds providers. The tests here
     * are about a connector the catalogue does not carry, so they say what it carries rather than
     * depend on what models.dev lists today.</p>
     *
     * @param baseDir  the directory the catalogue keeps its copy in
     * @param listings what each provider says it serves
     * @return the directory the command is given
     */
    private static ModelDirectory directory(Path baseDir, ProviderModelListing listings) {
        ModelCatalog catalogue = PinnedCatalog.of(baseDir, Map.of(
                "anthropic", provider(PinnedCatalog.model("claude-sonnet-4-5", 200_000, 64_000),
                                      PinnedCatalog.model("claude-opus-4-1", 200_000, 32_000))));
        return new ModelDirectory(new ProviderRegistry(), catalogue, listings,
                                  new ContextWindow(catalogue));
    }

    @Test
    public void aconnectorThatPublishesItsOwnListIsCountedRatherThanCalledEmpty() {
        listing(named("a", "b", "c"));
        models.execute(new String[] {});

        assertThat(rowFor(SELF_LISTING))
                .as("the provider named three models, so the table must not say none")
                .endsWith("3");
    }

    @Test
    public void aconnectorThatCouldAnswerButDidNotIsAdashRatherThanAzero() {
        listing(List.of());
        models.execute(new String[] {});

        assertThat(rowFor(SELF_LISTING)).endsWith("-");
        assertThat(output.getAllOutput())
                .as("a dash on its own is a symbol the reader has to guess at")
                .contains("publishes its own model list");
    }

    @Test
    public void aconnectorTheCatalogueCarriesIsCountedFromTheCatalogue() {
        listing(List.of());
        models.execute(new String[] {});

        // Anthropic is in the catalogue, so its count is known without asking anyone.
        assertThat(rowFor("anthropic")).doesNotEndWith("-").doesNotEndWith(" 0");
    }

    @Test
    public void thesummarySaysWhichCommandSelectsAmodel() {
        listing(List.of());
        models.execute(new String[] {});

        String printed = output.getAllOutput();
        assertThat(printed).contains("Choosing a model");
        assertThat(printed).contains("models <connector>");
        assertThat(printed)
                .as("the one command that changes which model answers")
                .contains("models use <connector> <model>");
    }

    @Test
    public void alistingOfOneConnectorSaysWhatToTypeNext() {
        listing(named("gpt-x"));
        models.execute(new String[] {SELF_LISTING});

        assertThat(output.getAllOutput()).contains("models use " + SELF_LISTING + " <model>");
    }

    @Test
    public void searchFindsAmodelOnlyTheConnectorKnowsAbout() {
        // The catalogue has no entry for this provider, so before this the search covered every
        // provider except the ones the user had actually configured.
        listing(named("zzz-unique-model"));
        models.execute(new String[] {"find", "zzz-unique"});

        String printed = output.getAllOutput();
        assertThat(printed).contains("zzz-unique-model");
        assertThat(printed).contains(SELF_LISTING);
    }

    /**
     * Stubs the live listing so no test here depends on a provider being reachable.
     *
     * @param named what every asked provider answers with
     */
    private void listing(List<ModelsDevModel> named) {
        when(listing.fetch(any(), any(), any())).thenReturn(named);
        when(listing.fetchForEveryConnector(any(), any(), any())).thenReturn(named);
    }

    /** @return one catalogue-shaped entry per id */
    private static List<ModelsDevModel> named(String... ids) {
        return Arrays.stream(ids).map(id -> {
            ModelsDevModel model = new ModelsDevModel();
            model.setId(id);
            model.setName(id);
            return model;
        }).toList();
    }

    /** @return the connector table's row for this id, trimmed, or "" when it is not there */
    private String rowFor(String connectorId) {
        for (String line : output.getAllOutput().split("\n")) {
            String plain = line.replaceAll("\u001B\\[[0-9;]*m", "").trim();
            if (plain.startsWith(connectorId + " ")) {
                return plain;
            }
        }
        return "";
    }
}
