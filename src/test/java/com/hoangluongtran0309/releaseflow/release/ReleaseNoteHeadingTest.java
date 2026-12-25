package com.hoangluongtran0309.releaseflow.release;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class ReleaseNoteHeadingTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "# Release 1.5.0\n\nThe inbox.\n",
            "# Bản phát hành 1.5.0\n\nThe inbox.\n",
            "# Release 1.5.0\r\n\r\nThe inbox.\n",
            "# Release 1.5.0\nThe inbox.\n"
    })
    void removesTheHeadingReleaseFlowWroteInEitherLanguage(String note) {
        assertThat(ReleaseNoteHeading.removedFrom(note, "1.5.0")).isEqualTo("The inbox.\n");
    }

    @Test
    void matchesAVersionAsTheNoteWritesIt() {
        assertThat(ReleaseNoteHeading.removedFrom("# Release 1.5.0\\_rc\\*1\n\nThe inbox.\n", "1.5.0_rc*1"))
                .isEqualTo("The inbox.\n");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "# Release 1.5.0, for operators\n\nThe inbox.\n",
            "# Release 1.4.0\n\nThe inbox.\n",
            "## Release 1.5.0\n\nThe inbox.\n",
            "Release 1.5.0\n\nThe inbox.\n",
            "The inbox.\n\n# Release 1.5.0\n",
            "# Release 1.5.0\n",
            "# Release 1.5.0"
    })
    void keepsAnyOtherFirstLineAndAHeadingWithNothingAfterIt(String note) {
        assertThat(ReleaseNoteHeading.removedFrom(note, "1.5.0")).isEqualTo(note);
    }

    @Test
    void keepsTheIndentOfWhatFollows() {
        assertThat(ReleaseNoteHeading.removedFrom("# Release 1.5.0\n\n    code\n", "1.5.0")).isEqualTo("    code\n");
    }
}
