package com.hoangluongtran0309.releaseflow.automation;

import org.commonmark.node.AbstractVisitor;
import org.commonmark.node.Code;
import org.commonmark.node.Document;
import org.commonmark.node.HardLineBreak;
import org.commonmark.node.HtmlBlock;
import org.commonmark.node.HtmlInline;
import org.commonmark.node.Image;
import org.commonmark.node.Link;
import org.commonmark.node.Node;
import org.commonmark.node.Paragraph;
import org.commonmark.node.SoftLineBreak;
import org.commonmark.node.SourceSpan;
import org.commonmark.node.Text;
import org.commonmark.parser.IncludeSourceSpans;
import org.commonmark.parser.Parser;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * A note's CommonMark as Notion-flavored Markdown v2 reads it the same way (ADR-0024, amended
 * 2026-12-24). v2 takes {@code <file>} for its own tag and refuses the page, reads
 * {@code $...$} as math, and refuses an image inside a line of text. So in text, each
 * {@code <} and {@code $} is escaped, and such an image becomes a link. Code, autolinks, and
 * link targets are not text and stay as written, and so does what is already escaped.
 */
final class NotionMarkdown {

    private static final Parser PARSER = Parser.builder()
            .includeSourceSpans(IncludeSourceSpans.BLOCKS_AND_INLINES)
            .build();
    // Escaping a tag can show code or another tag that the tag had hidden. Each pass escapes every
    // tag the last one found, so only contrived text needs more than a few.
    private static final int MAX_PASSES = 8;

    private NotionMarkdown() {
    }

    static String of(String markdown) {
        String text = withoutRawHtml(markdown);
        text = withImagesAsLinks(text);
        return escaped(text);
    }

    // Raw HTML goes first: what looks like code inside it is code only once the tag is text.
    private static String withoutRawHtml(String markdown) {
        String text = markdown;
        for (int pass = 0; pass < MAX_PASSES; pass++) {
            TreeSet<Integer> tags = new TreeSet<>();
            PARSER.parse(text).accept(new AbstractVisitor() {
                @Override
                public void visit(HtmlInline node) {
                    tags.add(start(node));
                }

                @Override
                public void visit(HtmlBlock node) {
                    // Its first tag opens the block; the rest is read again as text.
                    tags.add(start(node));
                }
            });
            if (tags.isEmpty()) {
                return text;
            }
            StringBuilder next = new StringBuilder(text);
            for (int at : tags.descendingSet()) {
                next.insert(text.indexOf('<', at), '\\');
            }
            text = next.toString();
        }
        return text;
    }

    private static String withImagesAsLinks(String markdown) {
        // By where each image starts, last first, so a replacement moves nothing before it.
        TreeMap<Integer, Image> images = new TreeMap<>();
        PARSER.parse(markdown).accept(new AbstractVisitor() {
            @Override
            public void visit(Image image) {
                if (!onItsOwn(image, markdown)) {
                    images.put(start(image), image);
                }
            }
        });
        StringBuilder text = new StringBuilder(markdown);
        for (Map.Entry<Integer, Image> entry : images.descendingMap().entrySet()) {
            int start = entry.getKey();
            Image image = entry.getValue();
            text.replace(start, end(image), insideLink(image) ? alt(image) : link(image));
            // "!" right before the link would make it an image again.
            if (start > 0 && text.charAt(start - 1) == '!' && !isEscaped(text, start - 1)) {
                text.insert(start - 1, '\\');
            }
        }
        return text.toString();
    }

    // Notion makes a block of an image alone in its paragraph, with a blank line on both sides.
    private static boolean onItsOwn(Image image, String markdown) {
        Node paragraph = image.getParent();
        return paragraph instanceof Paragraph
                && paragraph.getParent() instanceof Document
                && image.getPrevious() == null
                && image.getNext() == null
                && markdown.substring(0, start(image)).matches("(?s)\\s*|.*\\R[ \\t]*\\R[ \\t]*")
                && markdown.substring(end(image)).matches("(?s)\\s*|[ \\t]*\\R[ \\t]*\\R.*");
    }

    private static boolean insideLink(Image image) {
        for (Node parent = image.getParent(); parent != null; parent = parent.getParent()) {
            if (parent instanceof Link) {
                return true;
            }
        }
        return false;
    }

    private static String link(Image image) {
        String target = image.getDestination().replace("\\", "%5C").replace(" ", "%20")
                .replace("(", "%28").replace(")", "%29").replace("<", "%3C").replace(">", "%3E");
        return target.isEmpty() ? alt(image) : "[" + alt(image) + "](" + target + ")";
    }

    /** The image's alt text, or its address when it has none, as text of one line. */
    private static String alt(Image image) {
        StringBuilder alt = new StringBuilder();
        image.accept(new AbstractVisitor() {
            @Override
            public void visit(Text text) {
                alt.append(text.getLiteral());
            }

            @Override
            public void visit(Code code) {
                alt.append(code.getLiteral());
            }

            @Override
            public void visit(SoftLineBreak lineBreak) {
                alt.append(' ');
            }

            @Override
            public void visit(HardLineBreak lineBreak) {
                alt.append(' ');
            }
        });
        return NotionActionExecutor.escapeLine(alt.toString().isBlank() ? image.getDestination() : alt.toString());
    }

    private static String escaped(String markdown) {
        TreeSet<Integer> marks = new TreeSet<>();
        PARSER.parse(markdown).accept(new AbstractVisitor() {
            @Override
            public void visit(Link link) {
                if (markdown.charAt(start(link)) != '<') {
                    visitChildren(link);
                }
            }

            @Override
            public void visit(Text text) {
                for (SourceSpan span : text.getSourceSpans()) {
                    int end = span.getInputIndex() + span.getLength();
                    for (int at = span.getInputIndex(); at < end; at++) {
                        char character = markdown.charAt(at);
                        if ((character == '<' || character == '$') && !isEscaped(markdown, at)) {
                            marks.add(at);
                        }
                    }
                }
            }
        });
        StringBuilder text = new StringBuilder(markdown);
        for (int at : marks.descendingSet()) {
            text.insert(at, '\\');
        }
        return text.toString();
    }

    private static boolean isEscaped(CharSequence text, int at) {
        int backslashes = 0;
        while (backslashes < at && text.charAt(at - 1 - backslashes) == '\\') {
            backslashes++;
        }
        return backslashes % 2 == 1;
    }

    private static int start(Node node) {
        return node.getSourceSpans().getFirst().getInputIndex();
    }

    private static int end(Node node) {
        List<SourceSpan> spans = node.getSourceSpans();
        return spans.getLast().getInputIndex() + spans.getLast().getLength();
    }
}
