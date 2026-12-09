package com.eonmux.cadetcoder.commands;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Which result hosts a {@code websearch} keeps, and the domains a person adds when asked. */
public class DomainFilterTest {

    @Test
    public void anEmptyFilterAdmitsEveryHostAndEvenAnUnknownOne() {
        DomainFilter filter = new DomainFilter(null, null);

        assertThat(filter.admits("example.com")).isTrue();
        assertThat(filter.admits(null)).isTrue();
    }

    @Test
    public void anAllowedDomainAdmitsItselfAndItsSubdomainsOnly() {
        DomainFilter filter = new DomainFilter(List.of("Example.com"), List.of());

        assertThat(filter.admits("example.com")).isTrue();
        assertThat(filter.admits("docs.EXAMPLE.com")).isTrue();
        assertThat(filter.admits("notexample.com")).isFalse();
        assertThat(filter.admits(null)).isFalse();
    }

    @Test
    public void aBlockedDomainWinsOverAnAllowedOne() {
        DomainFilter filter = new DomainFilter(List.of("example.com"), List.of("spam.example.com"));

        assertThat(filter.admits("www.example.com")).isTrue();
        assertThat(filter.admits("spam.example.com")).isFalse();
    }

    @Test
    public void aBlankDomainMatchesNothing() {
        DomainFilter filter = new DomainFilter(List.of(), List.of("  "));

        assertThat(filter.admits("example.com")).isTrue();
    }

    @Test
    public void theFilterKeepsItsOwnCopyOfTheLists() {
        List<String> allowed = new ArrayList<>(List.of("example.com"));
        DomainFilter filter  = new DomainFilter(allowed, List.of());

        allowed.add("other.org");

        assertThat(filter.allowed()).containsExactly("example.com");
    }

    @Test
    public void anAnswerAddsEachAllowAndBlockLineAndIgnoresTheRest() {
        DomainFilter filter = new DomainFilter(List.of("kept.org"), List.of());

        DomainFilter answered = filter.withAnswer("ALLOW: docs.example.com\nnothing here\nblock: spam.com ");

        assertThat(answered.allowed()).containsExactly("kept.org", "docs.example.com");
        assertThat(answered.blocked()).containsExactly("spam.com");
        assertThat(filter.allowed()).containsExactly("kept.org");
        assertThat(filter.blocked()).isEmpty();
    }
}
