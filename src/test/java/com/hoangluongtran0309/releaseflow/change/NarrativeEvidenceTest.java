package com.hoangluongtran0309.releaseflow.change;

import com.hoangluongtran0309.releaseflow.jira.LinkedIssue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/** #111, ADR-0035 amended 2026-12-31: a true quotation is found however it was marked up. */
class NarrativeEvidenceTest {

    private static final String DESCRIPTION = """
            ## Pages of backups

            Adds `?limit=N` to the **backups** endpoint; see [the API guide](https://example.com/api "API") for the rest.
            The console does not use it yet \u2013 it says "no objects checked" and doesn't change.

            - Sets `max_tokens` on every call
            - Keeps the old default\\_size
              > quoted: a page holds 50 rows
            1. Upgrade the server
            2. Upgrade the CLI (v2.1)
            - [x] Tests cover the parameter

            | Name | Default |
            | --- | --- |
            | limit | 100 |
            """;

    @ParameterizedTest
    @ValueSource(strings = {
            "Adds `?limit=N` to the **backups** endpoint",
            "Adds ?limit=N to the backups endpoint",
            "adds  '?limit=N'\\nto the BACKUPS endpoint.",
            "Adds “?limit=N” to the backups endpoint",
            "backups endpoint; see the API guide for the rest",
            "backups endpoint; see [the API guide](https://example.com/api \"API\") for the rest",
            "https://example.com/api",
            "does not use it yet - it says ‘no objects checked’ and doesn’t change",
            "it says no objects checked and doesn't change",
            "Sets max_tokens on every call",
            "Sets max_tokens on every call - Keeps the old default_size",
            "Sets max_tokens on every call Keeps the old default_size",
            "a page holds 50 rows",
            "1. Upgrade the server 2. Upgrade the CLI (v2.1)",
            "Upgrade the server\nUpgrade the CLI (v2.1)",
            "Tests cover the parameter",
            "[x] Tests cover the parameter",
            "| limit | 100 |",
            "Pages of backups",
            "## Pages of backups"
    })
    void findsATrueQuotationWhateverItsMarks(String passage) {
        assertThat(NarrativeEvidence.found(passage, request(DESCRIPTION, List.of(), ""))).isEqualTo(passage.strip());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Recent backups load faster in the console",
            // Another number, another word, a word left out, and two passages joined.
            "a page holds 500 rows",
            "Adds ?limit=N to the restores endpoint",
            "The console does use it yet",
            "Adds ?limit=N … Upgrade the server",
            // The middle of words is no passage.
            "ets max_token",
            "end",
            // Marks alone say nothing.
            "", "  ", "**", "- `", "...",
            // Translated, which the prompt forbids.
            "Thêm ?limit=N vào endpoint backups"
    })
    void refusesWhatIsNotThere(String passage) {
        assertThat(NarrativeEvidence.found(passage, request(DESCRIPTION, List.of(), ""))).isEmpty();
    }

    @Test
    void looksInEverythingThatWasSentAboutTheChangeAndInNothingElse() {
        LinkedIssue issue = new LinkedIssue("APP-7", "Page the backups list", "Lists of 10,000 rows time out.", "Story", "Done",
                "https://acme.atlassian.net/browse/APP-7");
        AiClassificationRequest request = request(null, List.of(issue), "Operators read the console every morning.");

        assertThat(List.of("Tidy exporter", "good first issue", "main", "APP-7", "Page the backups list",
                "10,000 rows time out", "Operators read the console"))
                .allSatisfy(passage -> assertThat(NarrativeEvidence.found(passage, request)).isEqualTo(passage));
        // An audience's intent and a category's name are ours, not the change's; and one passage is one text.
        assertThat(List.of("Rollback and monitoring", "Maintenance", "Tidy exporter good first issue"))
                .allSatisfy(passage -> assertThat(NarrativeEvidence.found(passage, request)).isEmpty());
    }

    @Test
    void aTextTheRequestCutIsSearchedAsItWasSent() {
        String description = "Adds paging. " + "x".repeat(AiClassificationPrompt.DESCRIPTION_LIMIT) + " Never sent.";

        assertThat(NarrativeEvidence.found("Adds paging", request(description, List.of(), ""))).isEqualTo("Adds paging");
        assertThat(NarrativeEvidence.found("Never sent", request(description, List.of(), ""))).isEmpty();
    }

    @Test
    void aLongerPassageThatIsThereIsStillOneAndOnlyItsStartIsKept() {
        String words = IntStream.rangeClosed(1, 40).mapToObj(n -> "word" + n).collect(Collectors.joining(" "));

        String kept = NarrativeEvidence.found(words, request(words, List.of(), ""));

        assertThat(kept).startsWith("word1 ").endsWith(" word30…");
    }

    // Anyone who opens a pull request can write such a line, and a pattern that recurses on it overflows the stack.
    @Test
    void aLongRunOfQuotationMarksInTheDescriptionIsRead() {
        AiClassificationRequest request = request("Adds paging\n" + ">".repeat(4_000), List.of(), "");

        assertThat(NarrativeEvidence.found("Adds paging", request)).isEqualTo("Adds paging");
    }

    @Test
    void aLongRunOfQuotationMarksInTheContextIsRead() {
        AiClassificationRequest request = request("", List.of(), ">".repeat(4_000) + " Operators read the console");

        assertThat(NarrativeEvidence.found("Operators read the console", request)).isEqualTo("Operators read the console");
    }

    @Test
    void aLongRunOfQuotationMarksAsThePassageSaysNothing() {
        assertThat(NarrativeEvidence.found(">".repeat(4_000), request(DESCRIPTION, List.of(), ""))).isEmpty();
    }

    @Test
    void aPassageLongerThanADescriptionAsSentIsRefusedEvenWhenItsWordsAreThere() {
        AiClassificationRequest request = request("Adds paging", List.of(), "");
        int spaces = AiClassificationPrompt.DESCRIPTION_LIMIT - "Addspaging".length();

        assertThat(NarrativeEvidence.found("Adds" + " ".repeat(spaces) + "paging", request)).isNotEmpty();
        assertThat(NarrativeEvidence.found("Adds" + " ".repeat(spaces + 1) + "paging", request)).isEmpty();
    }

    private static AiClassificationRequest request(String description, List<LinkedIssue> issues, String context) {
        AiClassificationRequest base = OpenAiCompatibleClassifierTest.request(description, null, "en");
        return new AiClassificationRequest(base.changeId(), base.title(), base.description(), base.labels(),
                base.targetBranch(), issues, base.outputLanguage(), base.lockedCategory(), base.categories(),
                base.audiences(), base.contextThreshold(), base.trackerIssue(), context, base.dependencyUpdate(),
                base.contextCap(), base.narrativesOnly());
    }
}
