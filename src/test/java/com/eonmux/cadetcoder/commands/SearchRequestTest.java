package com.eonmux.cadetcoder.commands;

import org.junit.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** How a {@code websearch} reads its arguments, and how picocli's values are turned back into them. */
public class SearchRequestTest {

    @Test
    public void wordsAreTheQueryAndFlagsFillTheFilterAndCount() {
        SearchRequest request = SearchRequest.parse(
                new String[] {"java", "-a", "docs.oracle.com", "records", "--block=spam.com", "-n", "3"});

        assertThat(request.error()).isNull();
        assertThat(request.query()).isEqualTo("java records");
        assertThat(request.filter().allowed()).containsExactly("docs.oracle.com");
        assertThat(request.filter().blocked()).containsExactly("spam.com");
        assertThat(request.maxResults()).isEqualTo(3);
    }

    @Test
    public void withoutAcountTheDefaultIsUsed() {
        SearchRequest request = SearchRequest.parse(new String[] {"java"});

        assertThat(request.maxResults()).isEqualTo(SearchRequest.DEFAULT_RESULTS);
    }

    @Test
    public void aFlagWithNoValueAfterItIsPartOfTheQuery() {
        SearchRequest request = SearchRequest.parse(new String[] {"java", "-a"});

        assertThat(request.query()).isEqualTo("java -a");
        assertThat(request.filter().allowed()).isEmpty();
    }

    @Test
    public void aCountThatIsNotAnumberIsRefused() {
        SearchRequest request = SearchRequest.parse(new String[] {"java", "-n", "many"});

        assertThat(request.error())
                .isEqualTo("Invalid value for --num-results: 'many' is not a valid integer");
    }

    @Test
    public void aCountOutsideTheRangeIsRefused() {
        String expected = "--num-results must be between 1 and " + SearchRequest.MAX_RESULTS;

        assertThat(SearchRequest.parse(new String[] {"q", "-n", "0"}).error()).isEqualTo(expected);
        assertThat(SearchRequest.parse(new String[] {"q", "-n", "26"}).error()).isEqualTo(expected);
    }

    @Test
    public void picocliValuesBecomeTheArgumentsTheyStandFor() {
        String[] args = SearchRequest.argv(new String[] {"java", "records"},
                                           new String[] {"a.com"}, new String[] {"b.com"}, 7);

        assertThat(args).containsExactly("java", "records", "-a", "a.com", "-b", "b.com", "-n", "7");
    }

    @Test
    public void absentValuesAndTheDefaultCountAreLeftOut() {
        assertThat(SearchRequest.argv(null, null, null, SearchRequest.DEFAULT_RESULTS)).isEmpty();
        assertThat(SearchRequest.argv(null, null, null, null)).isEmpty();
    }
}
