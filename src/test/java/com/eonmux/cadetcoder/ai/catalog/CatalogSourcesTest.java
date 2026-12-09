package com.eonmux.cadetcoder.ai.catalog;

import org.junit.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What is accepted as a catalog when one source is read, so that the next source is tried when it
 * is not.
 */
public class CatalogSourcesTest {

    @Test
    public void nothingReadIsNoCatalog() {
        assertThat(CatalogSources.parse(null, "test")).isEmpty();
        assertThat(CatalogSources.parse("  ", "test")).isEmpty();
    }

    @Test
    public void textThatIsNotACatalogIsNoCatalog() {
        Optional<Map<String, ModelsDevProvider>> parsed = CatalogSources.parse("{not json", "test");

        assertThat(parsed).isEmpty();
    }

    @Test
    public void aCatalogWithAnEmptyProviderIsNoCatalog() {
        Optional<Map<String, ModelsDevProvider>> parsed =
                CatalogSources.parse("{\"acme\": null}", "test");

        assertThat(parsed).isEmpty();
    }

    @Test
    public void idsLeftOutAreTakenFromTheKeysTheyAreFiledUnder() {
        String json = "{\"acme\": {\"name\": \"Acme\", \"models\": {\"rocket-1\": {\"name\": \"Rocket\"}}}}";

        Map<String, ModelsDevProvider> catalog = CatalogSources.parse(json, "test").orElseThrow();

        assertThat(catalog.get("acme").getId()).isEqualTo("acme");
        assertThat(catalog.get("acme").getModels().get("rocket-1").getId()).isEqualTo("rocket-1");
    }

    @Test
    public void theCatalogHandedOutCannotBeChangedByWhoeverReadsIt() {
        Map<String, ModelsDevProvider> catalog =
                CatalogSources.parse("{\"acme\": {\"id\": \"acme\"}}", "test").orElseThrow();

        assertThatThrownBy(() -> catalog.remove("acme")).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    public void theBundledSnapshotIsACatalog() throws IOException {
        String json;
        try (InputStream in = CatalogSources.class.getResourceAsStream(CatalogSources.BUNDLED_SNAPSHOT)) {
            json = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }

        Optional<Map<String, ModelsDevProvider>> snapshot = CatalogSources.parse(json, "test");

        assertThat(snapshot).hasValueSatisfying(catalog -> assertThat(catalog).isNotEmpty());
    }
}
