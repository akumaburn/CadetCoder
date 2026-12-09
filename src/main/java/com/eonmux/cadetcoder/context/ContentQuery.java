package com.eonmux.cadetcoder.context;

import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.analysis.TokenStream;
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute;
import org.apache.lucene.index.Term;
import org.apache.lucene.search.BooleanClause;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.QueryVisitor;
import org.apache.lucene.search.TermQuery;

import java.io.IOException;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * The query to run over the index's {@code content} field for what somebody wrote.
 *
 * <h2>Why the query language is never involved</h2>
 *
 * <p>Nobody who uses this types a query language. {@code edit} passes the edit request, the agent
 * loop passes the task, and {@code search} passes the words the user typed. All three are prose,
 * and prose is full of the characters Lucene's parser reserves. One {@code /} opens a regular
 * expression that runs to the end of the text, so any mention of a file path would throw:</p>
 *
 * <pre>
 * Cannot parse 'edit src/main/java/.../ColorTheme.java': Lexical error at line 1, column 60.
 * Encountered: &lt;EOF&gt; after prefix "/ColorTheme.java" (in lexical state 2)
 * </pre>
 *
 * <p>Escaping the text and parsing it anyway would answer that and leave a second failure in place:
 * the parser refuses a query of more than {@link IndexSearcher#getMaxClauseCount()} terms, which a
 * pasted specification reaches. Running the text through the analyzer instead settles both. The
 * parser never sees it, so no character is syntax, and the clauses are counted as they are made
 * rather than discovered to be too many at the end.</p>
 *
 * <p>The analyzer is the one the index was built with, so the terms here are the terms the index
 * holds. Repeats are dropped: a word twice in a request is not twice as relevant, and the room it
 * would take belongs to the next word.</p>
 *
 * <p>Stateless and thread-safe.</p>
 */
final class ContentQuery {

    /** The field the query searches, which holds each file's text. */
    static final String FIELD = "content";

    /**
     * The most terms this tool puts in one search.
     *
     * <p>Relevance saturates long before this. A query is scored on how many of its terms a file
     * carries, so past a couple of hundred every file matches a few and none stands out. What
     * follows in a long request is context for the model to read, not words to search on.</p>
     */
    private static final int MAX_QUERY_TERMS = 256;

    private ContentQuery() {
    }

    /**
     * @param analyzer the analyzer the index was built with
     * @param text     what to search for, as it was written
     * @return the query, or {@code null} when there is nothing to search for
     * @throws IOException if the analyzer cannot read the text
     */
    static Query forText(Analyzer analyzer, String text) throws IOException {
        Set<String> terms = termsOf(analyzer, text);
        if (terms.isEmpty()) {
            // A search for nothing, which is what a blank request or one made entirely of
            // punctuation comes to. Answered with no matches rather than with a failure.
            return null;
        }
        BooleanQuery.Builder query = new BooleanQuery.Builder();
        for (String term : terms) {
            query.add(new TermQuery(new Term(FIELD, term)), BooleanClause.Occur.SHOULD);
        }
        return query.build();
    }

    private static Set<String> termsOf(Analyzer analyzer, String text) throws IOException {
        Set<String> terms = new LinkedHashSet<>();
        try (TokenStream tokens = analyzer.tokenStream(FIELD, text == null ? "" : text)) {
            CharTermAttribute term = tokens.addAttribute(CharTermAttribute.class);
            tokens.reset();
            while (terms.size() < maxQueryTerms() && tokens.incrementToken()) {
                terms.add(term.toString());
            }
            tokens.end();
        }
        return terms;
    }

    /**
     * The terms Lucene actually matches on, taken from the parsed query rather than from the query
     * text.
     *
     * <p>They are the same terms the index holds -- analysed, folded and stripped of the syntax the
     * parser understood -- so the lines picked out with them are the lines that earned the hit, and
     * not the lines that happen to contain what the user typed.</p>
     *
     * @param query a query built by {@link #forText}
     * @return the text of each term it searches the content field for
     */
    static Set<String> contentTerms(Query query) {
        Set<Term> matchedTerms = new HashSet<>();
        query.visit(QueryVisitor.termCollector(matchedTerms));
        Set<String> wanted = new HashSet<>();
        for (Term term : matchedTerms) {
            if (FIELD.equals(term.field())) {
                wanted.add(term.text());
            }
        }
        return wanted;
    }

    /**
     * The most terms one search may carry.
     *
     * <p>{@link #MAX_QUERY_TERMS} is the number this tool wants, and Lucene's own clause limit is
     * the number it will accept. The smaller of the two applies, so raising ours can never build a
     * query Lucene refuses.</p>
     *
     * @return the cap
     */
    private static int maxQueryTerms() {
        return Math.min(MAX_QUERY_TERMS, IndexSearcher.getMaxClauseCount());
    }
}
