package com.hoangluongtran0309.releaseflow.automation;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** What a note's Markdown says about the links Notion may add to it (ADR-0024, amended 2026-12-31). */
class NotionLinksTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "Edit cli.properties first.", "See README.md.", "It listens on localhost.", "Open localhost:8090 now.",
            "The host is app.example.com, port 80.", "# About README.md", "- One\n  - Two in cli.properties",
            "> Quoted README.md", "Written cli\\.properties with an escape.", "Bold **cli**.properties.",
            "| File | Use |\n|---|---|\n| cli.properties | settings |", "1. LOCALHOST",
            "![README.md](https://example.com/a.png)", "Not linked by Notion, but read: build.gradle."})
    void findsANameNotionMayLink(String note) {
        assertThat(NotionLinks.of(note).anyName()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "", "Nothing here.", "Version 1.6.0 and v2.0.0-rc.1.", "That is, e.g. this. Or i.e. that.",
            "In code: `cli.properties` and `localhost`.", "```\ncurl localhost\n```", "    indented localhost",
            "The note's own [README.md](https://example.com/README.md).", "Open http://localhost:8090/a.html now.",
            "See <https://example.com/a>.", "Localhosts and mylocalhost.", "End.\n\nNext."})
    void findsNoneWhereNotionLinksNothingOrTheNoteDecides(String note) {
        assertThat(NotionLinks.of(note).anyName()).isFalse();
    }

    @Test
    void tellsUnderWhichBlockANameIs() {
        NotionLinks note = NotionLinks.of("""
                - Plain parent
                  - Plain child
                - Parent of a name
                  - Child in cli.properties
                - Parent of a code name
                  - Child in `cli.properties`

                > Quote in README.md
                >
                > - Item
                """);

        assertThat(note.block("Plain parent")).get().matches(block -> !block.nameBelow());
        assertThat(note.block("Parent of a name")).get().matches(NotionLinks.Block::nameBelow);
        assertThat(note.block("Parent of a code name")).get().matches(block -> !block.nameBelow());
        // Its own name is read with the block itself, so nothing under it needs reading.
        assertThat(note.block("Quote in README.md")).get().matches(block -> !block.nameBelow());
        assertThat(note.block("Somebody else's words")).isEmpty();
        assertThat(note.anyNameInTables()).isFalse();
    }

    @Test
    void findsABlockByItsTextHoweverNotionWrapsIt() {
        NotionLinks note = NotionLinks.of("One line\nand *another*.\n\n- [ ] A ~~task~~ here\n\n> First.\n>\n> Second.");

        assertThat(note.block("One line\nand another.")).isPresent();
        assertThat(note.block("One line and another.")).isPresent();
        assertThat(note.block("A task here")).isPresent();
        assertThat(note.block("First.")).isPresent();
        assertThat(note.block("First.\nSecond.")).isPresent();
    }

    @Test
    void readsATablesRowsByTheirCells() {
        NotionLinks note = NotionLinks.of("""
                Before the table
                | File | Use |
                |:---|---:|
                | cli.properties | `a \\| b` |
                | [README.md](http://readme.md) | |
                """);

        assertThat(note.anyNameInTables()).isTrue();
        assertThat(note.block("Before the table")).isPresent();
        assertThat(note.row(List.of("File", "Use"))).isPresent();
        assertThat(note.row(List.of("cli.properties", "a | b"))).isPresent();
        NotionLinks.Block row = note.row(List.of("README.md", "")).orElseThrow();
        assertThat(NotionLinks.added("README.md", "http://readme.md/", row)).isFalse();
    }

    @Test
    void tellsNotionsLinkFromTheNotesOwn() {
        NotionLinks note = NotionLinks.of("""
                Edit cli.properties, or [README.md](http://readme.md), or [the file](http://cli.properties).
                """);
        NotionLinks.Block block = note.block("Edit cli.properties, or README.md, or the file.").orElseThrow();

        assertThat(NotionLinks.added("cli.properties", "http://cli.properties/", block)).isTrue();
        assertThat(NotionLinks.added("CLI.properties", "http://cli.properties", block)).isTrue();
        assertThat(NotionLinks.added("localhost:8090", "http://localhost:8090/", block)).isTrue();
        // The note's own, though it has exactly the form Notion's would have.
        assertThat(NotionLinks.added("README.md", "http://readme.md/", block)).isFalse();
        assertThat(NotionLinks.added("the file", "http://cli.properties", block)).isFalse();
        // Written in full, it leads where it says.
        assertThat(NotionLinks.added("http://localhost:8090", "http://localhost:8090", block)).isFalse();
        assertThat(NotionLinks.added("cli.properties", "https://elsewhere.example/", block)).isFalse();
        assertThat(NotionLinks.added("plain", null, block)).isFalse();
    }

    @Test
    void readsLongAndHostileTextInNoTime() {
        String word = "a".repeat(200_000);
        String dots = "a.".repeat(200_000);

        assertThat(NotionLinks.of(word + "\n\n" + dots).anyName()).isFalse();
    }
}
