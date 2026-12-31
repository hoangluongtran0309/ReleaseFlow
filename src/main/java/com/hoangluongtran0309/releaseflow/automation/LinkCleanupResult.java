package com.hoangluongtran0309.releaseflow.automation;

/**
 * How one step that removes Notion's links ended. {@code remaining} is null when the page was not
 * read to its end, so nobody can say how many are left; {@code reason} is null when none is.
 */
record LinkCleanupResult(int removed, Integer remaining, String reason) {

    // The delivery recorded no link to a page, so nothing was called.
    static final String PAGE_UNKNOWN = "notion_links_page_unknown";
    // Notion refused to show the page's content: the integration lacks Read content.
    static final String READ_DENIED = "notion_links_read_denied";
    // Notion refused to change a block: the integration lacks Update content.
    static final String UPDATE_DENIED = "notion_links_update_denied";
    // Somebody else edited the page last, or it is gone, in the trash, or no longer shared.
    static final String PAGE_CHANGED = "notion_links_page_changed";
    // The step's calls or time ran out.
    static final String LIMIT_REACHED = "notion_links_limit_reached";
    // Notion did not answer, failed to, or asked for a longer wait than the step has.
    static final String UNANSWERED = "notion_links_unanswered";
    // Notion refused a block without its link, or kept the link.
    static final String REFUSED = "notion_links_refused";
    // The link is in a block the step does not repair.
    static final String OTHER_BLOCK = "notion_links_other_block";
    // The step's worker stopped, so nobody knows how far it got.
    static final String STEP_STOPPED = "notion_links_step_stopped";

    static LinkCleanupResult clean(int removed) {
        return new LinkCleanupResult(removed, null, null);
    }

    static LinkCleanupResult linksRemain(int removed, Integer remaining, String reason) {
        return new LinkCleanupResult(removed, remaining, reason);
    }
}
