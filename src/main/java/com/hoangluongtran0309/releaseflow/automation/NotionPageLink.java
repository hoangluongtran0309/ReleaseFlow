package com.hoangluongtran0309.releaseflow.automation;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.Optional;

/**
 * The page a Notion delivery's recorded link names, read the same way by the correction offer
 * and by the run (ADR-0046, amended 2026-12-13, parts 1 and 6), so whatever is offered the run
 * can find.
 *
 * <p>A delivery recorded the {@code url} Notion answered its create with, as it was; every
 * release since v1.0.0 has done so. Notion's page URL ends with the page's ID, 32 hexadecimal
 * digits, after the title and a hyphen or on their own: {@code https://www.notion.so/Title-{id}}
 * before Notion moved its links in 2026, {@code https://app.notion.com/p/Title-{id}} since. Only
 * the ID is used: every call goes to the deployment's own Notion address, never to the link's
 * host, so the host is not checked and a change of Notion's domain refuses nothing.
 */
final class NotionPageLink {

    private static final int ID_LENGTH = 32;

    private NotionPageLink() {
    }

    /** The page ID at the end of the link, in lower case, or empty when it names no page. */
    static Optional<String> pageId(String link) {
        if (link == null) {
            return Optional.empty();
        }
        final URI uri;
        try {
            uri = new URI(link);
        } catch (URISyntaxException exception) {
            return Optional.empty();
        }
        String path = uri.getRawPath();
        if (!"https".equalsIgnoreCase(uri.getScheme() == null ? "" : uri.getScheme())
                || uri.getHost() == null || path == null) {
            return Optional.empty();
        }
        String segment = path.substring(path.lastIndexOf('/') + 1);
        if (segment.length() < ID_LENGTH) {
            return Optional.empty();
        }
        int start = segment.length() - ID_LENGTH;
        if (start > 0 && segment.charAt(start - 1) != '-') {
            return Optional.empty();
        }
        String id = segment.substring(start);
        for (int index = 0; index < id.length(); index++) {
            char character = id.charAt(index);
            boolean hex = (character >= '0' && character <= '9')
                    || (character >= 'a' && character <= 'f')
                    || (character >= 'A' && character <= 'F');
            if (!hex) {
                return Optional.empty();
            }
        }
        return Optional.of(id.toLowerCase(Locale.ROOT));
    }
}
