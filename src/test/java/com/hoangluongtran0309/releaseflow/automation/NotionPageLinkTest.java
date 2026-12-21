package com.hoangluongtran0309.releaseflow.automation;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/** How the correction offer and its run read the link a Notion delivery recorded. */
class NotionPageLinkTest {

    private static final String ID = "d093f1d200464ce78b36e58a3f0d8043";

    @ParameterizedTest
    @ValueSource(strings = {
            // The page object's url as Notion's reference shows it today, and as it was before
            // Notion moved its links in 2026; every release since v1.0.0 recorded it as answered.
            "https://app.notion.com/p/Avocado-" + ID,
            "https://www.notion.so/Avocado-" + ID,
            "https://www.notion.so/Release-v1-2-0-" + ID,
            "https://www.notion.so/" + ID,
            "https://app.notion.com/p/" + ID,
            "https://www.notion.so/acme/Release-1-4-0-" + ID,
            "https://app.notion.com/p/Release-1-4-0-D093F1D200464CE78B36E58A3F0D8043",
            "https://app.notion.com/p/Release-1-4-0-" + ID + "?pvs=4",
            "https://app.notion.com/p/Release-1-4-0-" + ID + "#heading"
    })
    void readsThePageIdAtTheEndOfTheLinkNotionGave(String link) {
        assertThat(NotionPageLink.pageId(link)).contains(ID);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {
            "",
            "not a link",
            "https://app.notion.com/p/Release-1-4-0",
            "https://app.notion.com/p/Release-1-4-0-d093f1d200464ce78b36e58a3f0d804",
            "https://app.notion.com/p/Release-1-4-0-d093f1d200464ce78b36e58a3f0d804g",
            "https://app.notion.com/p/Release140" + ID,
            "https://app.notion.com/p/Release-1-4-0-" + ID + "/",
            "https://app.notion.com/p/Release-1-4-0-d093f1d2-0046-4ce7-8b36-e58a3f0d8043",
            "https://app.notion.com/p/Release-1-4-0-d093f1d200464ce78b36e58a3f0d८०४३",
            "http://www.notion.so/Release-1-4-0-" + ID,
            "/p/Release-1-4-0-" + ID
    })
    void namesNoPageForAnythingElse(String link) {
        assertThat(NotionPageLink.pageId(link)).isEmpty();
    }
}
