package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.catalog.ModelsDevModel;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ProviderChoiceTest {

    private static final List<ModelsDevModel> MODELS = List.of(model("small"), model("large"));

    private static ModelsDevModel model(String id) {
        ModelsDevModel model = new ModelsDevModel();
        model.setId(id);
        return model;
    }

    @Test
    void aNumberChoosesThatModelFromTheList() {
        assertThat(ProviderChoice.modelChosen(MODELS, " 2 ")).isEqualTo("large");
    }

    @Test
    void aNumberOutsideTheListChoosesNothing() {
        assertThat(ProviderChoice.modelChosen(MODELS, "3")).isNull();
        assertThat(ProviderChoice.modelChosen(MODELS, "0")).isNull();
    }

    @Test
    void anIdIsUsedAsGivenEvenWhenTheServerDidNotListIt() {
        assertThat(ProviderChoice.modelChosen(MODELS, "unlisted-model")).isEqualTo("unlisted-model");
    }

    @Test
    void aBlankAnswerChoosesNothing() {
        assertThat(ProviderChoice.modelChosen(MODELS, "  ")).isNull();
        assertThat(ProviderChoice.modelChosen(MODELS, null)).isNull();
    }
}
