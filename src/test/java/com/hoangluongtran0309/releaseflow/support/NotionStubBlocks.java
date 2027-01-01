package com.hoangluongtran0309.releaseflow.support;

import org.commonmark.node.AbstractVisitor;
import org.commonmark.node.BlockQuote;
import org.commonmark.node.BulletList;
import org.commonmark.node.Code;
import org.commonmark.node.Document;
import org.commonmark.node.FencedCodeBlock;
import org.commonmark.node.HardLineBreak;
import org.commonmark.node.Heading;
import org.commonmark.node.Image;
import org.commonmark.node.Link;
import org.commonmark.node.ListItem;
import org.commonmark.node.Node;
import org.commonmark.node.Paragraph;
import org.commonmark.node.SoftLineBreak;
import org.commonmark.node.StrongEmphasis;
import org.commonmark.node.Text;
import org.commonmark.parser.Parser;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The blocks Notion would make of a page's Markdown, in the shape its API answers with. As the
 * trial of #238 saw it do, it links names that end in a top-level domain, and {@code localhost}, to
 * {@code http://} and the name in lower case, but not {@code build.gradle}.
 *
 * <p>A run whose colour a request names keeps it as one somebody chose, {@code default} included, and
 * only the app shows the difference: the API answers {@code default} for both, and code nobody chose
 * a colour for is red (seen on a real workspace on 2026-12-31).
 */
public final class NotionStubBlocks {

    private static final Pattern LINKED = Pattern.compile(
            "https?://[\\w./:-]*[\\w/]|(?i)(?<![\\w@.-])(?:localhost|[\\w-]+(?:\\.[\\w-]+)*\\.(?:properties|md|com|example))"
                    + "(?::\\d+)?(?![\\w-])");

    private final String markdown;
    private final AtomicInteger ids = new AtomicInteger();
    private final Map<String, Map<String, Object>> blocks = new LinkedHashMap<>();
    private final Map<String, List<Map<String, Object>>> children = new TreeMap<>();
    // By run, not by its content: two runs may read the same.
    private final Map<Map<String, Object>, String> chosenColours = new IdentityHashMap<>();

    NotionStubBlocks(String page, String markdown) {
        this.markdown = markdown;
        children.put(page, new ArrayList<>());
        addChildren(page, Parser.builder().build().parse(markdown), null);
    }

    boolean isOf(String markdown) {
        return this.markdown.equals(markdown);
    }

    synchronized List<Map<String, Object>> children(String parent) {
        return children.get(parent);
    }

    /** Each link on the page as {@code text -> address}, in reading order. */
    public synchronized List<String> links() {
        List<String> links = new ArrayList<>();
        blocks.values().forEach(block -> texts(block).forEach(run -> {
            if (run.get("href") != null) {
                links.add(run.get("plain_text") + " -> " + run.get("href"));
            }
        }));
        return links;
    }

    /** Each code run, and each run with a chosen colour, as {@code text: the colour the app shows}. */
    public synchronized List<String> colours() {
        List<String> colours = new ArrayList<>();
        blocks.values().forEach(block -> texts(block).forEach(run -> {
            boolean code = Boolean.TRUE.equals(((Map<?, ?>) run.get("annotations")).get("code"));
            if (code || chosenColours.containsKey(run)) {
                colours.add(run.get("plain_text") + ": " + chosenColours.getOrDefault(run, "red of code"));
            }
        }));
        return colours;
    }

    /** Gives the run with this text a colour, as somebody choosing one does. */
    public synchronized void colour(String text, String colour) {
        choose(blocks.values().stream().flatMap(block -> texts(block).stream())
                .filter(run -> run.get("plain_text").equals(text)).findFirst().orElseThrow(), colour);
    }

    private void choose(Map<String, Object> run, String colour) {
        Map<String, Object> annotations = new LinkedHashMap<>();
        ((Map<?, ?>) run.get("annotations")).forEach((name, value) -> annotations.put((String) name, value));
        annotations.put("color", colour);
        run.put("annotations", annotations);
        chosenColours.put(run, colour);
    }

    /** Each block as {@code type: text}, in the order they were made. */
    public synchronized List<String> texts() {
        return blocks.values().stream().map(block -> block.get("type") + ": " + plain(block)).toList();
    }

    /**
     * Adds a block Notion's Markdown would not make, such as one a test needs to see left alone,
     * to the page or under a block added before.
     */
    public synchronized String add(String parent, String type, Map<String, Object> content) {
        if (blocks.containsKey(parent)) {
            blocks.get(parent).put("has_children", true);
        }
        return (String) put(parent, type, new LinkedHashMap<>(content)).get("id");
    }

    /** One run as the API answers it. */
    public static Map<String, Object> run(String text, String address) {
        return run(text, address, false, false);
    }

    synchronized void edit(String text, String edited, String editor) {
        Map<String, Object> block = blocks.values().stream().filter(one -> plain(one).equals(text)).findFirst()
                .orElseThrow();
        content(block).put("rich_text", new ArrayList<>(List.of(run(edited, null))));
        block.put("last_edited_by", Map.of("object", "user", "id", editor));
    }

    /** Somebody edits a block in Notion and leaves its words, and Notion's links, as they were. */
    public synchronized void touch(String text, String editor) {
        blocks.values().stream().filter(one -> plain(one).equals(text)).findFirst().orElseThrow()
                .put("last_edited_by", Map.of("object", "user", "id", editor));
    }

    /** Replaces what the request names, as Notion does, and leaves the rest of the block alone. */
    synchronized Map<String, Object> update(String id, JsonNode body, String editor, boolean keepsLinks) {
        Map<String, Object> block = blocks.get(id);
        if (block == null) {
            return null;
        }
        JsonNode content = body.path((String) block.get("type"));
        if (!keepsLinks && content.has("rich_text")) {
            content(block).put("rich_text", read(content.path("rich_text")));
        }
        if (!keepsLinks && content.has("cells")) {
            List<Object> cells = new ArrayList<>();
            content.path("cells").forEach(cell -> cells.add(read(cell)));
            content(block).put("cells", cells);
        }
        block.put("last_edited_by", Map.of("object", "user", "id", editor));
        return block;
    }

    private List<Map<String, Object>> read(JsonNode texts) {
        List<Map<String, Object>> runs = new ArrayList<>();
        texts.forEach(text -> {
            Map<String, Object> run = run(
                    text.path("text").path("content").asString(""),
                    text.path("text").path("link").path("url").asString(null),
                    text.path("annotations").path("bold").asBoolean(false),
                    text.path("annotations").path("code").asBoolean(false));
            if (text.path("annotations").has("color")) {
                choose(run, text.path("annotations").path("color").asString());
            }
            runs.add(run);
        });
        return runs;
    }

    private void addChildren(String parent, Node node, Node except) {
        for (Node child = node.getFirstChild(); child != null; child = child.getNext()) {
            if (child != except) {
                add(parent, child);
            }
        }
    }

    private void add(String parent, Node node) {
        switch (node) {
            case Heading heading -> put(parent, "heading_" + Math.min(4, heading.getLevel()), text(heading));
            case Paragraph paragraph when paragraph.getFirstChild() instanceof Image image
                    && image.getNext() == null -> put(parent, "image", new LinkedHashMap<>(Map.of(
                    "type", "external", "caption", text(image).get("rich_text"))));
            case Paragraph paragraph when plain(paragraph).contains("|--") -> addTable(parent, plain(paragraph));
            case Paragraph paragraph -> put(parent, "paragraph", text(paragraph));
            case BlockQuote quote -> addContainer(parent, "quote", quote);
            case ListItem item -> addContainer(parent, item.getParent() instanceof BulletList
                    ? "bulleted_list_item" : "numbered_list_item", item);
            case FencedCodeBlock code -> put(parent, "code",
                    new LinkedHashMap<>(Map.of("rich_text", List.of(run(code.getLiteral(), null)))));
            case Document document -> addChildren(parent, document, null);
            default -> addChildren(parent, node, null);
        }
    }

    private void addContainer(String parent, String type, Node node) {
        Node first = node.getFirstChild();
        Map<String, Object> block = put(parent, type, text(first));
        addChildren((String) block.get("id"), node, first);
        block.put("has_children", children.containsKey((String) block.get("id")));
    }

    private void addTable(String parent, String text) {
        Map<String, Object> table = put(parent, "table", new LinkedHashMap<>(Map.of("has_column_header", true)));
        for (String line : text.split("\n")) {
            if (!line.contains("|--")) {
                List<Object> cells = new ArrayList<>();
                for (String cell : line.replaceAll("^\\||\\|$", "").split("\\|")) {
                    cells.add(text(Parser.builder().build().parse(cell.strip())).get("rich_text"));
                }
                put((String) table.get("id"), "table_row", new LinkedHashMap<>(Map.of("cells", cells)));
            }
        }
        table.put("has_children", true);
    }

    private Map<String, Object> put(String parent, String type, Map<String, Object> content) {
        String id = "block-" + ids.incrementAndGet();
        Map<String, Object> editor = Map.of("object", "user", "id", NotionStub.INTEGRATION);
        Map<String, Object> block = new LinkedHashMap<>();
        block.put("object", "block");
        block.put("id", id);
        block.put("created_by", editor);
        block.put("last_edited_by", editor);
        block.put("has_children", false);
        block.put("type", type);
        content.putIfAbsent("color", "default");
        block.put(type, content);
        blocks.put(id, block);
        children.computeIfAbsent(parent, key -> new ArrayList<>()).add(block);
        return block;
    }

    // The runs Notion makes of a text: its own links, and those it adds to names and addresses.
    private static Map<String, Object> text(Node node) {
        List<Map<String, Object>> runs = new ArrayList<>();
        node.accept(new AbstractVisitor() {
            private String address;
            private boolean bold;

            @Override
            public void visit(Text text) {
                String literal = text.getLiteral();
                if (address != null) {
                    runs.add(run(literal, address, bold, false));
                    return;
                }
                int from = 0;
                Matcher linked = LINKED.matcher(literal);
                while (linked.find()) {
                    if (linked.start() > from) {
                        runs.add(run(literal.substring(from, linked.start()), null, bold, false));
                    }
                    String name = linked.group();
                    runs.add(run(name, name.contains("://") ? name : "http://" + name.toLowerCase() + "/", bold, false));
                    from = linked.end();
                }
                if (from < literal.length()) {
                    runs.add(run(literal.substring(from), null, bold, false));
                }
            }

            @Override
            public void visit(Code code) {
                runs.add(run(code.getLiteral(), address, bold, true));
            }

            @Override
            public void visit(Link link) {
                address = link.getDestination();
                visitChildren(link);
                address = null;
            }

            @Override
            public void visit(StrongEmphasis strong) {
                bold = true;
                visitChildren(strong);
                bold = false;
            }

            @Override
            public void visit(SoftLineBreak lineBreak) {
                runs.add(run("\n", null, bold, false));
            }

            @Override
            public void visit(HardLineBreak lineBreak) {
                runs.add(run("\n", null, bold, false));
            }
        });
        return new LinkedHashMap<>(Map.of("rich_text", runs));
    }

    private static Map<String, Object> run(String text, String address, boolean bold, boolean code) {
        Map<String, Object> content = new LinkedHashMap<>();
        content.put("content", text);
        content.put("link", address == null ? null : Map.of("url", address));
        Map<String, Object> run = new LinkedHashMap<>();
        run.put("type", "text");
        run.put("text", content);
        run.put("annotations", Map.of("bold", bold, "italic", false, "strikethrough", false, "underline", false,
                "code", code, "color", "default"));
        run.put("plain_text", text);
        run.put("href", address);
        return run;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> content(Map<String, Object> block) {
        return (Map<String, Object>) block.get(block.get("type"));
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> texts(Map<String, Object> block) {
        List<Map<String, Object>> runs = new ArrayList<>();
        Map<String, Object> content = content(block);
        for (String field : List.of("rich_text", "caption")) {
            runs.addAll((List<Map<String, Object>>) content.getOrDefault(field, List.of()));
        }
        ((List<List<Map<String, Object>>>) content.getOrDefault("cells", List.of())).forEach(runs::addAll);
        return runs;
    }

    private static String plain(Map<String, Object> block) {
        StringBuilder plain = new StringBuilder();
        texts(block).forEach(run -> plain.append(run.get("plain_text")));
        return plain.toString();
    }

    private static String plain(Node node) {
        StringBuilder plain = new StringBuilder();
        node.accept(new AbstractVisitor() {
            @Override
            public void visit(Text text) {
                plain.append(text.getLiteral());
            }

            @Override
            public void visit(Code code) {
                plain.append('`').append(code.getLiteral()).append('`');
            }

            @Override
            public void visit(Link link) {
                plain.append('[');
                visitChildren(link);
                plain.append("](").append(link.getDestination()).append(')');
            }

            @Override
            public void visit(SoftLineBreak lineBreak) {
                plain.append('\n');
            }
        });
        return plain.toString();
    }
}
