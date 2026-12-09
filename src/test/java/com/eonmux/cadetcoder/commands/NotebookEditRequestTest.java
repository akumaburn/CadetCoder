package com.eonmux.cadetcoder.commands;

import org.junit.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * How {@code notebookedit} reads its arguments into a request.
 */
public class NotebookEditRequestTest {

    @Test
    public void aBareRequestReplacesWithNoTypeAndNoSource() {
        NotebookEditRequest request = NotebookEditRequest.parse(new String[] {"nb.ipynb", "c1"});

        assertThat(request).isEqualTo(
                new NotebookEditRequest("nb.ipynb", "c1", "", "replace", null, false));
    }

    @Test
    public void theWordsAfterTheCellIdAreTheSourceJoinedBySpaces() {
        NotebookEditRequest request =
                NotebookEditRequest.parse(new String[] {"nb.ipynb", "c1", "print(1)", "#", "note"});

        assertThat(request.source()).isEqualTo("print(1) # note");
    }

    @Test
    public void theTypeModeAndInteractiveFlagsAreReadInEitherSpelling() {
        NotebookEditRequest shortForm = NotebookEditRequest.parse(
                new String[] {"nb.ipynb", "c1", "-t", "code", "-m", "insert", "-i"});
        NotebookEditRequest longForm = NotebookEditRequest.parse(
                new String[] {"nb.ipynb", "c1", "--type", "code", "--mode", "insert", "--interactive"});

        assertThat(shortForm).isEqualTo(longForm);
        assertThat(shortForm.type()).isEqualTo("code");
        assertThat(shortForm.mode()).isEqualTo("insert");
        assertThat(shortForm.interactive()).isTrue();
    }

    @Test
    public void aFlagsValueIsTakenEvenWhenItLooksLikeAFlag() {
        NotebookEditRequest request =
                NotebookEditRequest.parse(new String[] {"nb.ipynb", "c1", "--type", "-m", "x"});

        assertThat(request.type()).isEqualTo("-m");
        assertThat(request.mode()).isEqualTo("replace");
        assertThat(request.source()).isEqualTo("x");
    }

    @Test
    public void aTypeFlagWithoutAValueIsRefusedByName() {
        assertThatThrownBy(() -> NotebookEditRequest.parse(new String[] {"nb.ipynb", "c1", "--type"}))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Flag --type requires a value");
    }

    @Test
    public void aModeFlagWithoutAValueIsRefusedByName() {
        assertThatThrownBy(() -> NotebookEditRequest.parse(new String[] {"nb.ipynb", "c1", "x", "-m"}))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Flag -m requires a value");
    }

    @Test
    public void aNullArgumentStandsForNothing() {
        NotebookEditRequest request =
                NotebookEditRequest.parse(new String[] {"nb.ipynb", "c1", null, "word"});

        assertThat(request.source()).isEqualTo("word");
    }

    @Test
    public void anEditNeedsANotebookAndACell() {
        assertThat(NotebookEditRequest.namesNotebookAndCell(new String[] {"nb.ipynb", "c1"})).isTrue();
        assertThat(NotebookEditRequest.namesNotebookAndCell(new String[] {"nb.ipynb"})).isFalse();
        assertThat(NotebookEditRequest.namesNotebookAndCell(new String[] {null, "c1"})).isFalse();
    }

    @Test
    public void noTypeOrANotebookTypeIsValid() {
        assertThat(request(null).hasValidType()).isTrue();
        assertThat(request("Markdown").hasValidType()).isTrue();
        assertThat(request("weird").hasValidType()).isFalse();
    }

    private static NotebookEditRequest request(String type) {
        return new NotebookEditRequest("nb.ipynb", "c1", "", "replace", type, false);
    }
}
