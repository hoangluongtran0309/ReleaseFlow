package com.hoangluongtran0309.releaseflow.automation;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/** A note as Notion-flavored Markdown v2 has to be given it (ADR-0024, amended 2026-12-24). */
class NotionMarkdownTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            Keep files under DIR/<target-id>/<file>. | Keep files under DIR/\\<target-id>/\\<file>.
            A <page>, a </page>, and a <br/>.        | A \\<page>, a \\</page>, and a \\<br/>.
            a < b, a <3 and <2 GB, and an open <file | a \\< b, a \\<3 and \\<2 GB, and an open \\<file
            Set $HOME and $PATH, for $5.             | Set \\$HOME and \\$PATH, for \\$5.
            **<id> in $HOME** and _$x_               | **\\<id> in \\$HOME** and _\\$x_
            [Read <id> for $5](https://e.com/)       | [Read \\<id> for \\$5](https://e.com/)
            # Move <file> to $HOME                   | # Move \\<file> to \\$HOME
            > - Move <file> to $HOME                 | > - Move \\<file> to \\$HOME
            """)
    void escapesTheCharactersV2ReadsAsItsOwn(String written, String sent) {
        assertThat(NotionMarkdown.of(written)).isEqualTo(sent);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Escaped \\<file> in \\$HOME, and &lt;file&gt; for &#36;5.",
            "Run `cp <file> $HOME` and ``a ` <b> $c``.",
            "```sh\ncp <file> $HOME\n```\n",
            "~~~\n<table>$x$</table>\n~~~\n",
            "Then:\n\n    cp <file> $HOME\n",
            "- Item\n\n  ```\n  <file> $HOME\n  ```\n",
            "See <https://example.com/?$top=5> and <mail@example.com>.",
            "[a](<https://example.com/a b> \"for $5\") and [b](https://example.com/?$top=5)",
            "- One\n  - Two\n    - Three\n\n## What's New\n\n**Bold**, _emphasis_, a > b, and [a link](https://example.com).\n"
    })
    void leavesCodeLinkTargetsAndEscapedTextAsWritten(String written) {
        assertThat(NotionMarkdown.of(written)).isEqualTo(written);
    }

    @Test
    void escapesOnlyABackslashThatIsNotEscapedItself() {
        assertThat(NotionMarkdown.of("\\\\<file> \\\\$HOME")).isEqualTo("\\\\\\<file> \\\\\\$HOME");
    }

    @Test
    void readsCodeThatAnHtmlBlockHidAsCode() {
        assertThat(NotionMarkdown.of("<details>\n<summary>More</summary>\nRun `cp <file> $HOME`.\n</details>\n"))
                .isEqualTo("\\<details>\n\\<summary>More\\</summary>\nRun `cp <file> $HOME`.\n\\</details>\n");
    }

    @Test
    void makesAnImageInsideALineALinkWithItsAltText() {
        assertThat(NotionMarkdown.of("Text ![chart](https://example.com/chart.png) more"))
                .isEqualTo("Text [chart](https://example.com/chart.png) more");
        assertThat(NotionMarkdown.of("- ![The *new* `<inbox>`](https://example.com/a.png \"title\")"))
                .isEqualTo("- [The new \\<inbox\\>](https://example.com/a.png)");
        assertThat(NotionMarkdown.of("See ![](https://example.com/a.png)."))
                .isEqualTo("See [https://example.com/a.png](https://example.com/a.png).");
        assertThat(NotionMarkdown.of("See ![shot][1].\n\n[1]: https://example.com/a.png\n"))
                .isEqualTo("See [shot](https://example.com/a.png).\n\n[1]: https://example.com/a.png\n");
        // A link cannot hold a link, so an image in one leaves its alt text.
        assertThat(NotionMarkdown.of("[![build](https://example.com/b.svg)](https://example.com/ci) passed"))
                .isEqualTo("[build](https://example.com/ci) passed");
        // Without alt text its address stands in, so the link around it never ends up empty.
        assertThat(NotionMarkdown.of("[![](https://example.com/b.svg)](https://example.com/ci) passed"))
                .isEqualTo("[https://example.com/b.svg](https://example.com/ci) passed");
        assertThat(NotionMarkdown.of("New!![chart](https://example.com/c.png)"))
                .isEqualTo("New\\![chart](https://example.com/c.png)");
        assertThat(NotionMarkdown.of("![a](https://example.com/a.png)\n![b](https://example.com/b.png)"))
                .isEqualTo("[a](https://example.com/a.png)\n[b](https://example.com/b.png)");
    }

    @Test
    void keepsAnImageThatIsABlockOfItsOwn() {
        String alone = "Before.\n\n![chart](https://example.com/chart.png)\n\nAfter.\n";
        assertThat(NotionMarkdown.of(alone)).isEqualTo(alone);
        assertThat(NotionMarkdown.of("![chart](https://example.com/chart.png)"))
                .isEqualTo("![chart](https://example.com/chart.png)");
        assertThat(NotionMarkdown.of("## Chart\n![chart](https://example.com/chart.png)\n"))
                .isEqualTo("## Chart\n[chart](https://example.com/chart.png)\n");
    }

    @Test
    void changesNothingTheSecondTime() {
        String once = NotionMarkdown.of("""
                <div>
                Move <file> to $HOME, or `<file>` to `$HOME`.
                </div>

                Text ![a <b> for $5](https://example.com/a.png) and <https://example.com>.
                """);
        assertThat(NotionMarkdown.of(once)).isEqualTo(once);
    }
}
