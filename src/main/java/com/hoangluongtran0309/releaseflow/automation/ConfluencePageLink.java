package com.hoangluongtran0309.releaseflow.automation;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;

/**
 * Where the link a Confluence delivery recorded points, read the same way by the correction
 * offer and by the run (ADR-0046, amended 2026-12-13, parts 1 and 6), so whatever is offered the
 * run can find. A link is a page when it is an HTTPS address with nothing but a host and the path
 * {@code /wiki/spaces/{space}/pages/{id}}, its ID all digits. A page on another site than the
 * action's own is told apart, since the site of an action can change after it delivered: a
 * correction is only ever written to the action's own site.
 *
 * <p>Both sides are compared as origins: the action's site as {@link ConfluenceSite#validated}
 * gives it, and the link's scheme and host in lower case. A delivery recorded its link from the
 * validated site, so a site written again in another case, or with a trailing slash, is still the
 * same site.
 *
 * @param kind   what the link names
 * @param pageId the page's ID when it names a page on the action's site, otherwise null
 */
record ConfluencePageLink(Kind kind, String pageId) {

    private static final String SPACES = "/wiki/spaces/";
    private static final String PAGES = "/pages/";
    private static final int MAX_ID_LENGTH = 32;

    enum Kind {
        /** A page on the action's own site. */
        PAGE,
        /** No link, or a link that names no page: nothing says which page to correct. */
        NO_PAGE,
        /** A page on another Confluence site than the action's. */
        OTHER_SITE
    }

    /** The link as the action whose validated site is {@code site} reads it. */
    static ConfluencePageLink of(String site, String link) {
        if (link == null) {
            return none();
        }
        final URI uri;
        try {
            uri = new URI(link);
        } catch (URISyntaxException exception) {
            return none();
        }
        String path = uri.getRawPath();
        boolean shaped = "https".equalsIgnoreCase(uri.getScheme() == null ? "" : uri.getScheme())
                && uri.getHost() != null
                && uri.getRawUserInfo() == null
                && uri.getPort() == -1
                && uri.getRawQuery() == null
                && uri.getRawFragment() == null
                && path != null
                && path.startsWith(SPACES);
        if (!shaped) {
            return none();
        }
        int pages = path.lastIndexOf(PAGES);
        if (pages < SPACES.length()) {
            return none();
        }
        String id = path.substring(pages + PAGES.length());
        if (!isNumeric(id)) {
            return none();
        }
        String origin = "https://" + uri.getHost().toLowerCase(Locale.ROOT);
        return origin.equals(site)
                ? new ConfluencePageLink(Kind.PAGE, id)
                : new ConfluencePageLink(Kind.OTHER_SITE, null);
    }

    private static ConfluencePageLink none() {
        return new ConfluencePageLink(Kind.NO_PAGE, null);
    }

    // Walked rather than matched, so no pattern is asked to back-track over a recorded string.
    private static boolean isNumeric(String value) {
        if (value.isEmpty() || value.length() > MAX_ID_LENGTH) {
            return false;
        }
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            if (character < '0' || character > '9') {
                return false;
            }
        }
        return true;
    }
}
