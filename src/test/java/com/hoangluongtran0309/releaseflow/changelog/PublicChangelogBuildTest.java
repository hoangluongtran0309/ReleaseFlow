package com.hoangluongtran0309.releaseflow.changelog;

import org.junit.jupiter.api.Test;
import org.springframework.boot.info.BuildProperties;

import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The build a public page's ETag names: one per deployment, the same on every request, and a
 * hash that does not spell out the version or the commit.
 */
class PublicChangelogBuildTest {

    private static final String COMMIT = "0123456789abcdef0123456789abcdef01234567";

    @Test
    void isTwelveHexDigitsOfTheVersionAndCommitsHash() {
        // printf '1.5.0\n0123456789abcdef0123456789abcdef01234567' | sha256sum
        assertThat(PublicChangelogController.build(build("1.5.0", COMMIT))).isEqualTo("9ce1462536ce");
        assertThat(PublicChangelogController.build(build("1.5.0-rc.1", COMMIT))).matches("[0-9a-f]{12}");
    }

    @Test
    void showsNeitherTheVersionNorTheCommit() {
        assertThat(PublicChangelogController.build(build("1.5.0", COMMIT)))
                .doesNotContain("1.5.0", COMMIT.substring(0, 7));
    }

    @Test
    void twoCommitsAreTwoBuildsAndOneBuildIsAlwaysTheSame() {
        String first = PublicChangelogController.build(build("1.5.0", COMMIT));
        assertThat(PublicChangelogController.build(build("1.5.0", "fedcba9876543210fedcba9876543210fedcba98")))
                .isNotEqualTo(first);
        assertThat(PublicChangelogController.build(build("1.5.1", COMMIT))).isNotEqualTo(first);
        assertThat(PublicChangelogController.build(build("1.5.0", COMMIT))).isEqualTo(first);
    }

    @Test
    void aBuildGivenNoCommitOrNoBuildInformationHashesUnknown() {
        assertThat(PublicChangelogController.build(build("0.0.0-SNAPSHOT", null)))
                .isEqualTo(PublicChangelogController.build(build("0.0.0-SNAPSHOT", "unknown")));
        assertThat(PublicChangelogController.build(null))
                .isEqualTo(PublicChangelogController.build(build("unknown", "unknown")));
    }

    private static BuildProperties build(String version, String commit) {
        Properties entries = new Properties();
        if (version != null) {
            entries.setProperty("version", version);
        }
        if (commit != null) {
            entries.setProperty("commit", commit);
        }
        return new BuildProperties(entries);
    }
}
