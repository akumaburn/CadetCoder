package com.eonmux.cadetcoder.security;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Which lines the shell reads only in ways the script naming follows.
 */
class FollowedLineTest {

    @Test
    void aPipeInsideQuotesIsText() {
        assertThat(FollowedLine.isFollowed("grep -E \"a|b\" notes.txt")).isTrue();
    }

    @Test
    void aVariableIsFollowedAndASubstitutionIsNot() {
        assertThat(FollowedLine.isFollowed("echo ${HOME} $? \"${PIPESTATUS[0]}\"")).isTrue();
        assertThat(FollowedLine.isFollowed("echo $(date)")).isFalse();
        assertThat(FollowedLine.isFollowed("echo ${NAME:-default}")).isFalse();
    }

    @Test
    void aLoneAmpersandIsNotFollowedButAndAndIs() {
        assertThat(FollowedLine.isFollowed("npm start &")).isFalse();
        assertThat(FollowedLine.isFollowed("npm test && npm run lint")).isTrue();
    }

    @Test
    void onlyARedirectionBetweenNumberedStreamsIsFollowed() {
        assertThat(FollowedLine.isFollowed("make 2>&1")).isTrue();
        assertThat(FollowedLine.isFollowed("make >& build.log")).isFalse();
        assertThat(FollowedLine.isFollowed("make >| build.log")).isFalse();
    }

    @Test
    void aDoubleSemicolonAndAPipeOfBothStreamsAreNotFollowed() {
        assertThat(FollowedLine.isFollowed("a ;; b")).isFalse();
        assertThat(FollowedLine.isFollowed("a |& b")).isFalse();
        assertThat(FollowedLine.isFollowed("a ; b | c")).isTrue();
    }

    @Test
    void nothingIsSpecialInsideSingleQuotes() {
        assertThat(FollowedLine.isFollowed("grep -E '\\.sh$' list")).isTrue();
    }

    @Test
    void aBackslashOrABacktickOutsideSingleQuotesIsNotFollowed() {
        assertThat(FollowedLine.isFollowed("echo a\\ b")).isFalse();
        assertThat(FollowedLine.isFollowed("echo \"`date`\"")).isFalse();
    }

    @Test
    void anUnclosedQuoteOrALineBreakIsNotFollowed() {
        assertThat(FollowedLine.isFollowed("echo \"open")).isFalse();
        assertThat(FollowedLine.isFollowed("echo 'a\nb'")).isFalse();
    }

    @Test
    void aPatternOutsideQuotesIsNotFollowed() {
        assertThat(FollowedLine.isFollowed("ls *.java")).isFalse();
        assertThat(FollowedLine.isFollowed("ls \"*.java\"")).isTrue();
    }
}
