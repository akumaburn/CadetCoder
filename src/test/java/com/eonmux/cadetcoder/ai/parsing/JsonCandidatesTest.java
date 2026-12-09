package com.eonmux.cadetcoder.ai.parsing;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class JsonCandidatesTest {

    @Test
    void anObjectInAFenceIsFoundOnce() {
        String reply = "Here:\n```json\n{\"action\": \"read\"}\n```\n";

        assertThat(JsonCandidates.in(reply)).containsExactly("{\"action\": \"read\"}");
    }

    @Test
    void eachBalancedObjectInProseIsACandidate() {
        String reply = "first {\"a\": {\"b\": 1}} then {\"c\": 2}";

        assertThat(JsonCandidates.in(reply)).containsExactly("{\"a\": {\"b\": 1}}", "{\"c\": 2}");
    }

    @Test
    void aBraceInsideAStringDoesNotEndTheObject() {
        String reply = "{\"pattern\": \"}\", \"x\": 1}";

        assertThat(JsonCandidates.in(reply)).containsExactly(reply);
    }

    @Test
    void textWithoutAnObjectHasNoCandidates() {
        assertThat(JsonCandidates.in("no json here")).isEmpty();
    }
}
