package com.eonmux.cadetcoder.commands;

import org.junit.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** How a {@code websearch} reads its arguments. */
public class WebSearchRequestTest {

    @Test
    public void wordsAreTheQueryAndFlagsFillTheFilterAndCount() {
        WebSearchRequest request = WebSearchRequest.parse(
                new String[] {"java", "-a", "docs.oracle.com", "records", "--block=spam.com", "-n", "3"});

        assertThat(request.error()).isNull();
        assertThat(request.query()).isEqualTo("java records");
        assertThat(request.filter().allowed()).containsExactly("docs.oracle.com");
        assertThat(request.filter().blocked()).containsExactly("spam.com");
        assertThat(request.maxResults()).isEqualTo(3);
    }

    @Test
    public void withoutAcountTheDefaultIsUsed() {
        WebSearchRequest request = WebSearchRequest.parse(new String[] {"java"});

        assertThat(request.maxResults()).isEqualTo(WebSearchRequest.DEFAULT_RESULTS);
    }

    @Test
    public void aFlagWithNoValueAfterItIsPartOfTheQuery() {
        WebSearchRequest request = WebSearchRequest.parse(new String[] {"java", "-a"});

        assertThat(request.query()).isEqualTo("java -a");
        assertThat(request.filter().allowed()).isEmpty();
    }

    @Test
    public void aCountThatIsNotAnumberIsRefused() {
        WebSearchRequest request = WebSearchRequest.parse(new String[] {"java", "-n", "many"});

        assertThat(request.error())
                .isEqualTo("Invalid value for --num-results: 'many' is not a valid integer");
    }

    @Test
    public void aCountOutsideTheRangeIsRefused() {
        String expected = "--num-results must be between 1 and " + WebSearchRequest.MAX_RESULTS;

        assertThat(WebSearchRequest.parse(new String[] {"q", "-n", "0"}).error()).isEqualTo(expected);
        assertThat(WebSearchRequest.parse(new String[] {"q", "-n", "26"}).error()).isEqualTo(expected);
    }
}
