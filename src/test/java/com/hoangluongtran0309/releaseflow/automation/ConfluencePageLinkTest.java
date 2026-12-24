package com.hoangluongtran0309.releaseflow.automation;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/** How the correction offer and its run read the link a Confluence delivery recorded. */
class ConfluencePageLinkTest {

    private static final String SITE = "https://acme.atlassian.net";

    private final ConfluenceSite sites = new ConfluenceSite();

    @Test
    void readsThePageIdAtTheEndOfAPageLinkOnTheActionsSite() {
        ConfluencePageLink link = ConfluencePageLink.of(SITE, SITE + "/wiki/spaces/42/pages/65601");

        assertThat(link.kind()).isEqualTo(ConfluencePageLink.Kind.PAGE);
        assertThat(link.pageId()).isEqualTo("65601");
    }

    @Test
    void comparesTheSitesAsOriginsSoACosmeticChangeIsStillTheSameSite() {
        // The action's site as it is checked before every call, whatever case or slashes it was written with.
        for (String written : new String[]{"https://acme.atlassian.net", "HTTPS://ACME.Atlassian.NET",
                "https://acme.atlassian.net/", "  https://Acme.atlassian.net///  "}) {
            String site = sites.validated(written);
            assertThat(ConfluencePageLink.of(site, SITE + "/wiki/spaces/42/pages/65601").kind())
                    .isEqualTo(ConfluencePageLink.Kind.PAGE);
            assertThat(ConfluencePageLink.of(site, "https://ACME.atlassian.net/wiki/spaces/42/pages/65601").kind())
                    .isEqualTo(ConfluencePageLink.Kind.PAGE);
        }
    }

    @Test
    void tellsAPageOnAnotherSiteApart() {
        for (String link : new String[]{"https://other.atlassian.net/wiki/spaces/42/pages/65601",
                "https://acme.atlassian.net.evil.test/wiki/spaces/42/pages/65601"}) {
            ConfluencePageLink read = ConfluencePageLink.of(SITE, link);
            assertThat(read.kind()).isEqualTo(ConfluencePageLink.Kind.OTHER_SITE);
            assertThat(read.pageId()).isNull();
        }
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {
            "",
            "not a link",
            SITE,
            SITE + "/wiki/spaces/42",
            SITE + "/wiki/spaces/42/overview",
            SITE + "/wiki/spaces/42/pages/",
            SITE + "/wiki/spaces/42/pages/65601x",
            SITE + "/wiki/spaces/42/pages/65601/Release+1.5.0",
            SITE + "/wiki/pages/65601",
            SITE + "/wiki/spaces/pages/65601",
            SITE + "/wiki/spaces/42/pages/65601?focus=1",
            SITE + "/wiki/spaces/42/pages/65601#top",
            "http://acme.atlassian.net/wiki/spaces/42/pages/65601",
            "https://acme.atlassian.net:8443/wiki/spaces/42/pages/65601",
            "https://user@acme.atlassian.net/wiki/spaces/42/pages/65601",
            "https://other.atlassian.net/wiki/spaces/42/overview",
            "https://acme.atlassian.net/wiki/spaces/42/pages/123456789012345678901234567890123"
    })
    void namesNoPageForAnythingElse(String link) {
        ConfluencePageLink read = ConfluencePageLink.of(SITE, link);

        assertThat(read.kind()).isEqualTo(ConfluencePageLink.Kind.NO_PAGE);
        assertThat(read.pageId()).isNull();
    }
}
