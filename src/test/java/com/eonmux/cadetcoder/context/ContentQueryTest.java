package com.eonmux.cadetcoder.context;

import org.apache.lucene.analysis.standard.StandardAnalyzer;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.Query;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Turning what somebody typed into the query the index is searched with.
 *
 * <p>Locks that the text is analysed rather than parsed, that nothing to search for is an absent
 * query rather than a failure, that the number of terms is capped, and that the terms read back
 * from a query are the ones it searches the content field for.</p>
 */
class ContentQueryTest {

    private final StandardAnalyzer analyzer = new StandardAnalyzer();

    @Test
    void theTermsSearchedForAreTheAnalysedWordsOfTheText() throws IOException {
        Query query = ContentQuery.forText(analyzer, "Parse the CONFIG file");

        Set<String> terms = ContentQuery.contentTerms(query);

        assertThat(terms).contains("parse", "config", "file");
    }

    @Test
    void querySyntaxIsReadAsWords() throws IOException {
        Query query = ContentQuery.forText(analyzer, "title:(foo AND bar*)");

        Set<String> terms = ContentQuery.contentTerms(query);

        assertThat(terms).doesNotContain("bar*").contains("foo", "bar");
    }

    @Test
    void textWithNothingToSearchForIsNoQuery() throws IOException {
        assertThat(ContentQuery.forText(analyzer, "  ?! ")).isNull();
        assertThat(ContentQuery.forText(analyzer, null)).isNull();
    }

    @Test
    void aLongRequestIsCappedToAFixedNumberOfTerms() throws IOException {
        String text = IntStream.range(0, 1_000).mapToObj(i -> "word" + i)
                               .collect(Collectors.joining(" "));

        Query query = ContentQuery.forText(analyzer, text);

        assertThat(((BooleanQuery) query).clauses()).hasSize(256);
    }
}
