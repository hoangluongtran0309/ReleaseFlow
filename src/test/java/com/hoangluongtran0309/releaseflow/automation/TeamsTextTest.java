package com.hoangluongtran0309.releaseflow.automation;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class TeamsTextTest {

    @Test
    void showsWhatTheNoteEscapedWithoutItsBackslashes() {
        String note = """
                # Release 1.4.0

                Backups live under BACKUP_DIR/\\<target-id>/.

                ## ✨ New Features

                - add \\*bold\\* \\[link\\](x) \\<b\\>
                """;

        assertThat(TeamsText.render(note)).isEqualTo("""
                Release 1.4.0

                Backups live under BACKUP_DIR/<target-id>/.

                ✨ New Features

                - add *bold* [link](x) <b>""");
    }

    @Test
    void dropsMarkupButKeepsLinkAddressesAndCode() {
        assertThat(TeamsText.render("- **Export** — see [docs](https://example.com) and `tls_required`"))
                .isEqualTo("- Export — see \"docs\" (https://example.com) and \"tls_required\"");
    }

    @Test
    void writesNothingForAnEmptyNote() {
        assertThat(TeamsText.render("")).isEmpty();
        assertThat(TeamsText.render(null)).isEmpty();
    }

    @Test
    void startsACorrectionWithItsSubjectAndLineAndAFirstDeliveryAsAlways() {
        ActionCommand delivery = new ActionCommand(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), "1.4.0", "End user", "en", "# Release 1.4.0\n\nBody.", Map.of(), null);
        assertThat(TeamsActionExecutor.teamsMessage(delivery)).isEqualTo("Release 1.4.0\nRelease 1.4.0\n\nBody.");

        ActionCommand correction = new ActionCommand(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), "1.4.0", "End user", "en", "# Release 1.4.0\n\nBody.", Map.of(), null,
                new ActionCommand.Correction(UUID.randomUUID(), "End user", 2, "Say <b>every</b>.",
                        Instant.parse("2026-12-13T10:00:00Z")));
        // Teams shows plain text as written, so the reason reads as the person wrote it.
        assertThat(TeamsActionExecutor.teamsMessage(correction)).isEqualTo(
                "Corrected: Release 1.4.0\nCorrected on 13 December 2026: Say <b>every</b>.\n\nRelease 1.4.0\n\nBody.");
    }
}
