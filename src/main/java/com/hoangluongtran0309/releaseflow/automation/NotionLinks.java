package com.hoangluongtran0309.releaseflow.automation;

import org.commonmark.node.AbstractVisitor;
import org.commonmark.node.BlockQuote;
import org.commonmark.node.Code;
import org.commonmark.node.HardLineBreak;
import org.commonmark.node.Heading;
import org.commonmark.node.HtmlInline;
import org.commonmark.node.Image;
import org.commonmark.node.Link;
import org.commonmark.node.ListItem;
import org.commonmark.node.Node;
import org.commonmark.node.Paragraph;
import org.commonmark.node.SoftLineBreak;
import org.commonmark.node.SourceSpan;
import org.commonmark.node.Text;
import org.commonmark.parser.IncludeSourceSpans;
import org.commonmark.parser.Parser;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What the Markdown a Notion page was written from says about links (ADR-0024, amended
 * 2026-12-31): which names Notion may have turned into links, under which block they are, and
 * which links are the note's own. Notion adds a link to a bare {@code README.md} or
 * {@code localhost} whatever escapes surround it, and only a page's blocks show it did.
 */
final class NotionLinks {

    /** Between a table row's cells, which no text holds. */
    private static final String CELL = "\u0001";
    private static final Parser PARSER = Parser.builder()
            .includeSourceSpans(IncludeSourceSpans.BLOCKS)
            .build();
    // Labels joined by dots, or one alone; whether it is a name Notion may link is read below.
    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{N}_-]++(?:\\.[\\p{L}\\p{N}_-]++)*+");
    private static final Pattern LAST_LABEL = Pattern.compile("\\p{L}{2,}");
    private static final Pattern ADDRESS = Pattern.compile(
            "(?<![\\p{L}\\p{N}+.-])\\p{L}[\\p{L}\\p{N}+.-]*+://\\S*+");
    private static final Pattern SPACE = Pattern.compile("[\\s\\u00a0]+");
    private static final Pattern TASK = Pattern.compile("^\\[[ xX]] ");
    private static final Pattern TABLE_RULE =
            Pattern.compile("\\s*+\\|?+\\s*+:?+-++:?+\\s*+(?:\\|\\s*+:?+-++:?+\\s*+)*+\\|?+\\s*+");

    private final Map<String, Block> blocks = new HashMap<>();
    private boolean names;
    private boolean namesInTables;

    private NotionLinks() {
    }

    /** Reads the Markdown exactly as it was sent to Notion. */
    static NotionLinks of(String sent) {
        NotionLinks links = new NotionLinks();
        links.names = links.readChildren(PARSER.parse(sent), sent);
        return links;
    }

    /**
     * Whether the note holds a name Notion may turn into a link: {@code localhost}, or words joined
     * by dots whose last has two letters or more, outside code, the note's own links, and
     * addresses written in full. It finds more than Notion links, such as {@code build.gradle}:
     * that costs a few reads, where a list of top-level domains would go out of date.
     */
    boolean anyName() {
        return names;
    }

    boolean anyNameInTables() {
        return namesInTables;
    }

    /** The note's block with this text, or empty when the page holds one the note doesn't. */
    Optional<Block> block(String text) {
        return Optional.ofNullable(blocks.get(key(text)));
    }

    /** The note's table row with these cells. */
    Optional<Block> row(List<String> cells) {
        return Optional.ofNullable(blocks.get(rowKey(cells)));
    }

    /**
     * Whether Notion added the link: its address is {@code http://} and the text itself, and the
     * note has no such link of its own there. An address written in full keeps its link, since it
     * leads where it says.
     */
    static boolean added(String text, String address, Block block) {
        return hasShapeOfAdded(text, address) && !block.links().contains(own(text, address));
    }

    /** The same without knowing the note's block, for a link that can only be reported. */
    static boolean hasShapeOfAdded(String text, String address) {
        return address != null && !text.isBlank() && !text.contains("://")
                && normalized(address).equals(normalized("http://" + text.strip()));
    }

    /**
     * What is known of the blocks of the note with one text: the links the note has there, and
     * whether a name Notion may link is in a block under one of them.
     */
    record Block(Set<String> links, boolean nameBelow) {

        private Block with(Block other) {
            Set<String> both = new HashSet<>(links);
            both.addAll(other.links);
            return new Block(Set.copyOf(both), nameBelow || other.nameBelow);
        }
    }

    // Every method below returns whether what it read holds a name.

    private boolean readChildren(Node parent, String source) {
        boolean found = false;
        for (Node child = parent.getFirstChild(); child != null; child = child.getNext()) {
            found |= read(child, source);
        }
        return found;
    }

    private boolean read(Node node, String source) {
        return switch (node) {
            case Heading heading -> readText(heading);
            case Paragraph paragraph -> readParagraph(paragraph, source);
            case ListItem item -> readContainer(item, source);
            case BlockQuote quote -> readContainer(quote, source);
            default -> readChildren(node, source);
        };
    }

    // Notion keeps a list item's or a quote's first paragraph as its own text, and the rest as
    // blocks under it.
    private boolean readContainer(Node container, String source) {
        if (!(container.getFirstChild() instanceof Paragraph first)) {
            boolean below = readChildren(container, source);
            put(key(""), new Block(Set.of(), below));
            return below;
        }
        boolean own = readParagraph(first, source);
        boolean below = false;
        StringBuilder joined = new StringBuilder();
        Set<String> joinedLinks = new HashSet<>();
        for (Node child = container.getFirstChild(); child != null; child = child.getNext()) {
            if (child != first) {
                below |= read(child, source);
            }
            if (child instanceof Paragraph) {
                Inline inline = Inline.of(child);
                joined.append(inline.text).append(' ');
                joinedLinks.addAll(inline.links);
            }
        }
        Inline inline = Inline.of(first);
        put(key(inline.text.toString()), new Block(Set.copyOf(inline.links), below));
        put(key(TASK.matcher(inline.text).replaceFirst("")), new Block(Set.copyOf(inline.links), below));
        // A quote of several paragraphs may be one block with all of their text.
        put(key(joined.toString()), new Block(Set.copyOf(joinedLinks), below));
        return own || below;
    }

    private boolean readText(Node node) {
        Inline inline = Inline.of(node);
        put(key(inline.text.toString()), new Block(Set.copyOf(inline.links), false));
        return hasName(inline.names);
    }

    // CommonMark has no tables, so one is a paragraph to this parser; Notion makes it a table.
    private boolean readParagraph(Paragraph paragraph, String source) {
        List<String> lines = new ArrayList<>();
        for (SourceSpan span : paragraph.getSourceSpans()) {
            lines.add(source.substring(span.getInputIndex(), span.getInputIndex() + span.getLength()));
        }
        int rule = tableRule(lines);
        if (rule < 0) {
            return readText(paragraph);
        }
        boolean found = false;
        if (rule > 1) {
            String before = String.join("\n", lines.subList(0, rule - 1));
            found = readChildren(PARSER.parse(before), before);
        }
        for (int index = rule - 1; index < lines.size(); index++) {
            if (index != rule) {
                boolean inRow = readRow(cells(lines.get(index)));
                namesInTables |= inRow;
                found |= inRow;
            }
        }
        return found;
    }

    private static int tableRule(List<String> lines) {
        for (int index = 1; index < lines.size(); index++) {
            if (TABLE_RULE.matcher(lines.get(index)).matches() && lines.get(index - 1).contains("|")
                    && cells(lines.get(index)).size() == cells(lines.get(index - 1)).size()) {
                return index;
            }
        }
        return -1;
    }

    private boolean readRow(List<String> cells) {
        boolean found = false;
        List<String> texts = new ArrayList<>();
        Set<String> links = new HashSet<>();
        for (String cell : cells) {
            Inline inline = Inline.of(PARSER.parse(cell));
            texts.add(inline.text.toString());
            links.addAll(inline.links);
            found |= hasName(inline.names);
        }
        put(rowKey(texts), new Block(Set.copyOf(links), false));
        return found;
    }

    private static List<String> cells(String line) {
        String row = line.strip();
        if (row.startsWith("|")) {
            row = row.substring(1);
        }
        List<String> cells = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        for (int index = 0; index < row.length(); index++) {
            char character = row.charAt(index);
            if (character == '\\' && index + 1 < row.length()) {
                char next = row.charAt(++index);
                // "\|" is a pipe in the cell, in code too.
                if (next != '|') {
                    cell.append(character);
                }
                cell.append(next);
            } else if (character == '|') {
                cells.add(cell.toString().strip());
                cell.setLength(0);
            } else {
                cell.append(character);
            }
        }
        if (!cell.toString().isBlank()) {
            cells.add(cell.toString().strip());
        }
        return cells;
    }

    private void put(String key, Block block) {
        blocks.merge(key, block, Block::with);
    }

    private static boolean hasName(CharSequence text) {
        Matcher word = WORD.matcher(ADDRESS.matcher(text).replaceAll(" "));
        while (word.find()) {
            String found = word.group();
            int dot = found.lastIndexOf('.');
            if (dot < 0 ? found.equalsIgnoreCase("localhost")
                    : LAST_LABEL.matcher(found.substring(dot + 1)).matches()) {
                return true;
            }
        }
        return false;
    }

    private static String rowKey(List<String> cells) {
        int last = cells.size();
        while (last > 0 && key(cells.get(last - 1)).isEmpty()) {
            last--;
        }
        return CELL + String.join(CELL, cells.subList(0, last).stream().map(NotionLinks::key).toList());
    }

    // Notion may keep a line break where the note wraps, and shows "~~" as strikethrough.
    private static String key(CharSequence text) {
        return SPACE.matcher(text.toString().replace("~~", "")).replaceAll(" ").strip();
    }

    private static String own(String text, String address) {
        return key(text) + CELL + normalized(address);
    }

    private static String normalized(String address) {
        String lower = address.toLowerCase(Locale.ROOT);
        return lower.endsWith("/") ? lower.substring(0, lower.length() - 1) : lower;
    }

    /** One run of text: as read, with what may hold a name apart, and the links it has. */
    private static final class Inline extends AbstractVisitor {

        private final StringBuilder text = new StringBuilder();
        // The text outside code and links, with a space where they stood.
        private final StringBuilder names = new StringBuilder();
        private final Set<String> links = new HashSet<>();
        private boolean inLink;

        static Inline of(Node node) {
            Inline inline = new Inline();
            node.accept(inline);
            return inline;
        }

        @Override
        public void visit(Text node) {
            append(node.getLiteral(), !inLink);
        }

        @Override
        public void visit(HtmlInline node) {
            append(node.getLiteral(), !inLink);
        }

        @Override
        public void visit(Code node) {
            append(node.getLiteral(), false);
        }

        @Override
        public void visit(SoftLineBreak node) {
            append(" ", true);
        }

        @Override
        public void visit(HardLineBreak node) {
            append(" ", true);
        }

        @Override
        public void visit(Link node) {
            int start = text.length();
            inLink = true;
            visitChildren(node);
            inLink = false;
            links.add(own(text.substring(start), node.getDestination()));
        }

        // Only an image on its own is left in what Notion is sent; its alt text is its caption.
        @Override
        public void visit(Image node) {
            visitChildren(node);
        }

        private void append(String literal, boolean mayHoldAName) {
            text.append(literal);
            names.append(mayHoldAName ? literal : " ");
        }
    }
}
