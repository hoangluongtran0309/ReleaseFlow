package com.hoangluongtran0309.releaseflow.automation;

import com.hoangluongtran0309.releaseflow.support.NotionStub;
import com.hoangluongtran0309.releaseflow.support.NotionStubBlocks;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Removing the links Notion added to a page (ADR-0024, amended 2026-12-31), against a stand-in
 * that keeps a page's blocks and adds links to names as the trial of #238 saw Notion do.
 */
@ExtendWith(OutputCaptureExtension.class)
class NotionLinkCleanerTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final NotionStub NOTION = NotionStub.start();
    private static final String PAGE = NotionStub.PAGE_ID;
    private static final String NOTE = """
            ## Settings in cli.properties

            Set **cli.properties** or `cli.properties`, see [README.md](http://readme.md) and http://localhost:8090.

            - Plain item
              - Plain child
            - Parent item
              - Child on localhost

            > Quoted README.md

            | File | Use |
            |---|---|
            | cli.properties | settings |
            | other | [docs](https://example.com/docs) |
            """;

    private final FakePace pace = new FakePace();

    @AfterAll
    static void stopStub() {
        NOTION.close();
    }

    @BeforeEach
    void resetStub() {
        NOTION.reset();
    }

    @Test
    void removesOnlyTheLinksNotionAdded() {
        LinkCleanupResult result = clean(NOTE);

        assertThat(result).isEqualTo(LinkCleanupResult.clean(5));
        // The note's own links stay, one of them in exactly the form Notion's has.
        assertThat(NOTION.blocks(PAGE).links()).containsExactly(
                "README.md -> http://readme.md", "http://localhost:8090 -> http://localhost:8090",
                "docs -> https://example.com/docs");
        assertThat(NOTION.blocks(PAGE).texts()).contains(
                "heading_2: Settings in cli.properties", "bulleted_list_item: Child on localhost",
                "quote: Quoted README.md", "table_row: cli.propertiessettings");
        assertThat(NOTION.page(PAGE).lastEditedBy()).isEqualTo(NotionStub.INTEGRATION);
    }

    @Test
    void sendsABlockAsItWasReadWithoutThatLink() throws Exception {
        clean(NOTE);

        JsonNode paragraph = JSON.readTree(NOTION.requests().stream()
                .filter(request -> request.method().equals("PATCH"))
                .map(NotionStub.RecordedRequest::body).filter(body -> body.contains("paragraph"))
                .findFirst().orElseThrow());
        // Nothing but its text: the block's colour and what is under it are not named.
        assertThat(paragraph.propertyNames()).containsExactly("paragraph");
        assertThat(paragraph.path("paragraph").propertyNames()).containsExactly("rich_text");
        JsonNode bold = paragraph.path("paragraph").path("rich_text").get(1);
        assertThat(bold.path("text").path("content").asString()).isEqualTo("cli.properties");
        assertThat(bold.path("text").path("link").isNull()).isTrue();
        assertThat(bold.path("annotations").path("bold").asBoolean()).isTrue();
        assertThat(bold.path("annotations").has("color")).isFalse();
        assertThat(paragraph.toString()).contains("\"url\":\"http://readme.md\"");
        assertThat(NOTION.requests()).allSatisfy(request -> {
            assertThat(request.notionVersion()).isEqualTo("2026-03-11");
            assertThat(request.authorization()).isEqualTo("Bearer notion-integration-token");
        });
    }

    @Test
    void codeInARepairedBlockKeepsNotionsRed() {
        put("Set `max_rows` in cli.properties.\n\n| File | Use |\n|---|---|\n| README.md | `help` |");

        assertThat(clean()).isEqualTo(LinkCleanupResult.clean(2));

        assertThat(NOTION.blocks(PAGE).colours()).containsExactly("max_rows: red of code", "help: red of code");
    }

    @Test
    void aColourSomebodyChoseInARepairedBlockStays() {
        put("Set `max_rows` and `max_age` in cli.properties, **carefully**.");
        NOTION.blocks(PAGE).colour("max_age", "blue");
        NOTION.blocks(PAGE).colour("carefully", "yellow_background");

        assertThat(clean()).isEqualTo(LinkCleanupResult.clean(1));

        assertThat(NOTION.blocks(PAGE).colours()).containsExactly(
                "max_rows: red of code", "max_age: blue", "carefully: yellow_background");
    }

    @Test
    void readsOnlyUnderBlocksThatMayHoldALinkAndThePageBeforeEachWrite() {
        clean(NOTE);

        // The page, the parent of the name, and the table: not the item with a plain child.
        assertThat(paths("GET", "/v1/blocks/")).hasSize(3);
        assertThat(paths("GET", "/v1/pages/")).hasSize(5);
        assertThat(paths("PATCH", "/v1/blocks/")).hasSize(5);
        List<NotionStub.RecordedRequest> requests = NOTION.requests();
        IntStream.range(0, requests.size()).filter(index -> requests.get(index).method().equals("PATCH"))
                .forEach(index -> assertThat(requests.get(index - 1).path()).isEqualTo("/v1/pages/" + PAGE));
    }

    @Test
    void removesTheLinksOfACorrectionLineToo() {
        ActionCommand correction = command(NOTE, new ActionCommand.Correction(UUID.randomUUID(), "Users", 2,
                "Name cli.properties\nand localhost.", Instant.parse("2026-12-31T08:00:00Z")));
        NOTION.putPage(PAGE, page(NotionActionExecutor.sent(correction)));

        LinkCleanupResult result = cleaner().clean(correction, NotionStub.PAGE_URL);

        assertThat(result).isEqualTo(LinkCleanupResult.clean(7));
        assertThat(NOTION.blocks(PAGE).texts().getFirst())
                .contains("Corrected on").endsWith("Name cli.properties and localhost.");
    }

    @Test
    void callsNothingToRepairWhenNotionLinkedNothing() {
        assertThat(clean("Edit build.gradle.")).isEqualTo(LinkCleanupResult.clean(0));
        assertThat(NOTION.requests()).singleElement()
                .satisfies(request -> assertThat(request.path()).isEqualTo("/v1/blocks/" + PAGE + "/children"));
    }

    @Test
    void readsEveryPageOfBlocks() {
        put(IntStream.range(0, 5).mapToObj(index -> index + " in README.md\n\n").collect(Collectors.joining()));
        NOTION.pageSize(2);

        assertThat(clean()).isEqualTo(LinkCleanupResult.clean(5));
        assertThat(paths("GET", "/v1/blocks/")).hasSize(3);
    }

    @Test
    void stopsForTheWholePageOnceSomebodyElseEditedItLast() {
        put(NOTE);
        NOTION.editBlockByHand(PAGE, "Plain item", "Plain item, reworded");

        LinkCleanupResult result = clean();

        assertThat(result.removed()).isZero();
        assertThat(result.reason()).isEqualTo(LinkCleanupResult.PAGE_CHANGED);
        assertThat(paths("PATCH", "/")).isEmpty();
        assertThat(NOTION.page(PAGE).lastEditedBy()).isEqualTo(NotionStub.PERSON);
    }

    @Test
    void stopsWhenSomebodyEditsThePageBetweenTwoWrites() {
        put("One in README.md\n\nTwo in README.md\n\nThree in README.md\n\nFour");
        // Asked before every call: once the first link is gone, a person edits another block.
        pace.beforeEachCall(() -> {
            if (NOTION.blocks(PAGE).links().size() == 2
                    && !NOTION.page(PAGE).lastEditedBy().equals(NotionStub.PERSON)) {
                NOTION.editBlockByHand(PAGE, "Four", "Four, by hand");
            }
        });

        LinkCleanupResult result = clean();

        assertThat(result).isEqualTo(LinkCleanupResult.linksRemain(1, 2, LinkCleanupResult.PAGE_CHANGED));
        assertThat(paths("PATCH", "/")).hasSize(1);
        // A later correction still sees that a person edited the page.
        assertThat(NOTION.page(PAGE).lastEditedBy()).isEqualTo(NotionStub.PERSON);
    }

    @Test
    void neverWritesABlockAPersonEditedEvenWhenThePageNoLongerShowsIt() {
        put("One in README.md\n\nTwo in README.md");
        // The integration wrote elsewhere after the person did, so it is the page's last editor.
        NOTION.blocks(PAGE).touch("Two in README.md", NotionStub.PERSON);

        LinkCleanupResult result = clean();

        assertThat(result.reason()).isEqualTo(LinkCleanupResult.PAGE_CHANGED);
        assertThat(result.removed()).isZero();
        assertThat(paths("PATCH", "/")).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"trash", "archive", "delete"})
    void leavesAPageThatWasTakenAway(String how) {
        put(NOTE);
        switch (how) {
            case "trash" -> NOTION.trash(PAGE);
            case "archive" -> NOTION.archive(PAGE);
            default -> NOTION.deletePage(PAGE);
        }

        assertThat(clean().reason()).isEqualTo(LinkCleanupResult.PAGE_CHANGED);
        assertThat(paths("PATCH", "/")).isEmpty();
    }

    @Test
    void leavesTheLinksAndSaysSoWhenTheTokenMayNotReadOrUpdate() {
        put(NOTE);
        NOTION.failBlockReads(403, 1, null);
        assertThat(clean()).isEqualTo(LinkCleanupResult.linksRemain(0, null, LinkCleanupResult.READ_DENIED));

        put("One in README.md and localhost");
        NOTION.failBlockUpdates(403, 1, null);
        assertThat(clean()).isEqualTo(LinkCleanupResult.linksRemain(0, 2, LinkCleanupResult.UPDATE_DENIED));
        assertThat(paths("PATCH", "/")).hasSize(1);
    }

    @ParameterizedTest
    @CsvSource({"400", "404", "409"})
    void leavesABlockNotionRefusesAndRepairsTheRest(int status) {
        put("One in README.md\n\nTwo in README.md");
        NOTION.failBlockUpdates(status, 1, null);

        assertThat(clean()).isEqualTo(LinkCleanupResult.linksRemain(1, 1, LinkCleanupResult.REFUSED));
    }

    @Test
    void saysSoWhenNotionKeepsTheLink() {
        put("One in README.md");
        NOTION.keepLinks();

        assertThat(clean()).isEqualTo(LinkCleanupResult.linksRemain(0, 1, LinkCleanupResult.REFUSED));
    }

    @ParameterizedTest
    @ValueSource(ints = {500, 503, 529})
    void neverRepeatsAWriteThatMayHaveLanded(int status) {
        put("One in README.md\n\nTwo in README.md");
        NOTION.failBlockUpdates(status, 1, "1");

        assertThat(clean()).isEqualTo(LinkCleanupResult.linksRemain(0, 2, LinkCleanupResult.UNANSWERED));
        assertThat(paths("PATCH", "/")).hasSize(1);
        assertThat(pace.waits).isEmpty();
    }

    @Test
    void waitsOnceAsLongAsNotionAsksAndReadsThePageAgainBeforeTheWrite() {
        put("One in README.md\n\nTwo in README.md");
        NOTION.failBlockUpdates(429, 1, "7");

        assertThat(clean()).isEqualTo(LinkCleanupResult.clean(2));
        assertThat(pace.waits).containsExactly(Duration.ofSeconds(7));
        assertThat(paths("GET", "/v1/pages/")).hasSize(3);

        put("One in README.md");
        pace.waits.clear();
        NOTION.failBlockReads(429, 2, "1");
        assertThat(clean().reason()).isEqualTo(LinkCleanupResult.UNANSWERED);
        assertThat(pace.waits).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"59", "4294967295", "-1", "soon", ""})
    void doesNotWaitLongerThanTheStepHas(String retryAfter) {
        put("One in README.md");
        NOTION.failBlockReads(429, 1, retryAfter);

        assertThat(clean().reason()).isEqualTo(LinkCleanupResult.UNANSWERED);
        assertThat(pace.waits).isEmpty();
    }

    @Test
    void stopsAtFortyCalls() {
        String note = IntStream.range(0, 30).mapToObj(index -> index + " in README.md\n\n").collect(Collectors.joining());

        // One read of the blocks, then two calls for each block, and a last read with no write left.
        assertThat(clean(note)).isEqualTo(LinkCleanupResult.linksRemain(19, 11, LinkCleanupResult.LIMIT_REACHED));
        assertThat(NOTION.requests()).hasSize(NotionLinkCleaner.MAX_CALLS);
    }

    @Test
    void startsNoCallThatCouldEndAfterAMinute() {
        String note = IntStream.range(0, 5).mapToObj(index -> index + " in README.md\n\n").collect(Collectors.joining());
        // Every call takes nine seconds and may take ten, so the sixth, at 45 seconds, is the last.
        pace.eachCallTakes(Duration.ofSeconds(9));

        LinkCleanupResult result = clean(note, Duration.ofSeconds(30));

        assertThat(result).isEqualTo(LinkCleanupResult.linksRemain(2, 3, LinkCleanupResult.LIMIT_REACHED));
        assertThat(NOTION.requests()).hasSize(6);
    }

    @Test
    void countsALinkInABlockItDoesNotRepair() {
        String note = "![About README.md](https://example.com/a.png)\n\nOne in README.md";
        LinkCleanupResult result = clean(note);

        assertThat(result).isEqualTo(LinkCleanupResult.linksRemain(1, 1, LinkCleanupResult.OTHER_BLOCK));
        assertThat(NOTION.blocks(PAGE).links()).containsExactly("README.md -> http://readme.md/");
    }

    @Test
    void readsInsideABlockItDoesNotRepair() {
        put("Read README.md first");
        NotionStubBlocks blocks = NOTION.blocks(PAGE);
        String callout = blocks.add(PAGE, "callout", Map.of("rich_text", List.of(NotionStubBlocks.run("Note", null))));
        blocks.add(callout, "paragraph", Map.of("rich_text", List.of(NotionStubBlocks.run("Read ", null),
                NotionStubBlocks.run("README.md", "http://readme.md/"), NotionStubBlocks.run(" first", null))));

        // The note's own text is repaired there, as anywhere else on the page.
        assertThat(clean()).isEqualTo(LinkCleanupResult.clean(2));
        assertThat(blocks.links()).isEmpty();

        String inner = blocks.add(callout, "callout", Map.of("rich_text", List.of()));
        blocks.add(inner, "paragraph", Map.of("rich_text",
                List.of(NotionStubBlocks.run("cli.properties", "http://cli.properties/"))));

        // Text the note doesn't have keeps its link, however deep, and the result says so.
        assertThat(clean()).isEqualTo(LinkCleanupResult.linksRemain(0, 1, LinkCleanupResult.OTHER_BLOCK));
        assertThat(blocks.links()).containsExactly("cli.properties -> http://cli.properties/");
    }

    @ParameterizedTest
    @ValueSource(strings = {"child_page", "child_database"})
    void neverReadsInsideAnotherPage(String type) {
        put("Read README.md first");
        NotionStubBlocks blocks = NOTION.blocks(PAGE);
        String other = blocks.add(PAGE, type, Map.of("title", "Another page"));
        blocks.add(other, "paragraph", Map.of("rich_text",
                List.of(NotionStubBlocks.run("README.md", "http://readme.md/"))));

        assertThat(clean()).isEqualTo(LinkCleanupResult.clean(1));
        assertThat(paths("GET", "/v1/blocks/")).containsExactly("/v1/blocks/" + PAGE + "/children");
    }

    @Test
    void leavesTextTheNoteDoesNotHaveAndWhatItCannotSendBack() {
        put("One in README.md");
        NOTION.blocks(PAGE).add(PAGE, "paragraph", Map.of("rich_text",
                List.of(NotionStubBlocks.run("Not the note's ", null), NotionStubBlocks.run("README.md", "http://readme.md/"))));
        assertThat(clean()).isEqualTo(LinkCleanupResult.linksRemain(1, 1, LinkCleanupResult.OTHER_BLOCK));

        put("One @Ada in README.md");
        Map<String, Object> mention = new LinkedHashMap<>(NotionStubBlocks.run("@Ada", null));
        mention.put("type", "mention");
        NOTION.blocks(PAGE).add(PAGE, "paragraph", Map.of("rich_text", List.of(NotionStubBlocks.run("One ", null),
                mention, NotionStubBlocks.run(" in ", null), NotionStubBlocks.run("README.md", "http://readme.md/"))));
        assertThat(clean()).isEqualTo(LinkCleanupResult.linksRemain(1, 1, LinkCleanupResult.OTHER_BLOCK));
    }

    @Test
    void callsNothingWithoutAPageAndGivesUpOnOneItCannotReach(CapturedOutput output) {
        assertThat(cleaner().clean(command(NOTE, null), null).reason()).isEqualTo(LinkCleanupResult.PAGE_UNKNOWN);
        assertThat(NOTION.requests()).isEmpty();

        put("One in README.md");
        NOTION.failBlockReads(500, 1, null);
        assertThat(clean().reason()).isEqualTo(LinkCleanupResult.UNANSWERED);
        assertThat(output).contains("links may remain (notion_links_unanswered)")
                .doesNotContain("notion-integration-token").doesNotContain("One in");
    }

    private LinkCleanupResult clean(String note) {
        put(note);
        return clean();
    }

    private LinkCleanupResult clean(String note, Duration timeout) {
        put(note);
        return new NotionLinkCleaner(new ObjectMapper(), NOTION.baseUrl(), "2026-03-11", timeout, pace)
                .clean(command(put, null), NotionStub.PAGE_URL);
    }

    private LinkCleanupResult clean() {
        return cleaner().clean(command(put, null), NotionStub.PAGE_URL);
    }

    private String put;

    // The page as a delivery of the note left it, with the links Notion added.
    private void put(String note) {
        NOTION.reset();
        put = note;
        NOTION.putPage(PAGE, page(NotionActionExecutor.sent(command(note, null))));
    }

    private static NotionStub.Page page(String markdown) {
        return new NotionStub.Page(NotionStub.INTEGRATION, NotionStub.INTEGRATION, false, false, markdown);
    }

    private NotionLinkCleaner cleaner() {
        return new NotionLinkCleaner(new ObjectMapper(), NOTION.baseUrl(), "2026-03-11", Duration.ofSeconds(2), pace);
    }

    private static List<String> paths(String method, String prefix) {
        return NOTION.requests().stream().filter(request -> request.method().equals(method))
                .map(NotionStub.RecordedRequest::path).filter(path -> path.startsWith(prefix)).toList();
    }

    private static ActionCommand command(String note, ActionCommand.Correction correction) {
        return new ActionCommand(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "1.6.0",
                "Users", "en", note, Map.of(), "notion-integration-token", correction);
    }

    /** A clock that moves only as a test says: by each call made, and by each wait. */
    private static final class FakePace implements NotionLinkCleaner.Pace {

        private final List<Duration> waits = new ArrayList<>();
        private Duration callTime = Duration.ZERO;
        private Duration waited = Duration.ZERO;
        private Runnable beforeCall = () -> { };

        void eachCallTakes(Duration time) {
            callTime = time;
        }

        // The cleaner asks for the time before every call.
        void beforeEachCall(Runnable action) {
            beforeCall = action;
        }

        @Override
        public long nanoTime() {
            beforeCall.run();
            return callTime.multipliedBy(NOTION.requests().size()).plus(waited).toNanos();
        }

        @Override
        public void sleep(Duration wait) {
            waits.add(wait);
            waited = waited.plus(wait);
        }
    }
}
