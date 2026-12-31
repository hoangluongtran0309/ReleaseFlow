package com.hoangluongtran0309.releaseflow.change;

import com.hoangluongtran0309.releaseflow.jira.LinkedIssue;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.UnaryOperator;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds the passage an AI narrative says it rests on in what was sent about the change (#111;
 * ADR-0035, amended 2026-12-31): its title, labels, target branch, and description, its linked
 * issues, and the Project's context, each on its own and cut where the request cut it.
 *
 * <p>A passage is a true quotation whatever happened to its white space, letter case, Markdown
 * marks, or the shape of its quotation marks, dashes, and ellipses, and with or without a closing
 * full stop. Everything else must be the same, and it must start and end with whole words. Being
 * found says that the passage is there, never that the narrative follows from it.
 */
final class NarrativeEvidence {

    /** The prompt's own limit. A longer passage that is there is still one, but only its start is kept. */
    static final int WORDS = 30;
    static final int CHARACTERS = 500;

    private static final Pattern LINK = Pattern.compile("!?\\[([^\\]]*)]\\([^()\\s]*(?:\\s+\"[^\"]*\")?\\)");
    // A heading, a quotation, a list marker, or a task's box, at the start of a line. Possessive: a
    // repeated group is matched by recursion otherwise, and a long run of ">" overflows the stack.
    private static final Pattern LINE_START = Pattern.compile(
            "(?m)^[ \\t]*+(?:>[ \\t]*+)*+(?:(?:#{1,6}+|[-*+]|\\d++[.)])[ \\t]++)?+(?:\\[[ xX]][ \\t]++)?+");
    // The same marks once a list was copied onto one line, and a table's rule.
    private static final Pattern LOOSE_MARK = Pattern.compile("(?<!\\S)(?:#{1,6}|[-+>]|:?-{3,}:?)(?!\\S)");
    private static final Pattern ESCAPE = Pattern.compile("\\\\(\\p{Punct})");
    // The description reaches the AI inside JSON, where a line break reads as these two characters.
    private static final Pattern JSON_BREAK = Pattern.compile("\\\\[nrt]");
    private static final String MARKS = "`*_~|[]\"'“”„‟«»‹›‘’‚‛´″′";
    private static final Pattern DASHES = Pattern.compile("[‐‑‒–—―−]");
    private static final Pattern EDGES = Pattern.compile("^[\\s.,;:!?]+|[\\s.,;:!?]+$");

    private NarrativeEvidence() {
    }

    /** The passage as the AI wrote it, cut to {@link #WORDS} words, or empty when it is not in what was sent. */
    static String found(String passage, AiClassificationRequest request) {
        // No quotation of 30 words is longer than a description as sent, and the patterns below are slow on one.
        if (passage == null || passage.length() > AiClassificationPrompt.DESCRIPTION_LIMIT || passage.isBlank()) {
            return "";
        }
        List<String> sent = sent(request);
        // A link counts by its text first, then as it is written, and a number at the start of a
        // line as a list's, then as the text's own.
        boolean there = List.<UnaryOperator<String>>of(NarrativeEvidence::asRead, UnaryOperator.identity()).stream()
                .anyMatch(form -> {
                    Compact wanted = Compact.of(EDGES.matcher(plain(form.apply(passage))).replaceAll(""));
                    return wanted.hasWords() && sent.stream().anyMatch(text -> Compact.of(plain(form.apply(text))).contains(wanted));
                });
        return there ? cut(passage.strip()) : "";
    }

    private static List<String> sent(AiClassificationRequest request) {
        List<String> texts = new ArrayList<>();
        texts.add(request.title());
        texts.addAll(request.labels());
        texts.add(request.targetBranch());
        texts.add(AiClassificationPrompt.truncate(request.description()));
        for (LinkedIssue issue : request.linkedIssues()) {
            texts.add(issue.key());
            texts.add(issue.title());
            texts.add(issue.type());
            texts.add(issue.status());
            texts.add(AiClassificationPrompt.truncate(issue.description()));
        }
        texts.add(request.projectContext());
        return texts.stream().filter(Objects::nonNull).toList();
    }

    // Markdown as a reader sees it: a link is its text, and a line has no marker.
    private static String asRead(String text) {
        return LINE_START.matcher(LINK.matcher(text).replaceAll(link -> Matcher.quoteReplacement(link.group(1))))
                .replaceAll("");
    }

    private static String plain(String text) {
        String plain = ESCAPE.matcher(JSON_BREAK.matcher(text).replaceAll(" ")).replaceAll(NarrativeEvidence::unescaped);
        plain = DASHES.matcher(plain).replaceAll("-").replace("…", "...");
        return LOOSE_MARK.matcher(plain).replaceAll(" ").toLowerCase(Locale.ROOT);
    }

    private static String unescaped(MatchResult escape) {
        return Matcher.quoteReplacement(escape.group(1));
    }

    private static String cut(String passage) {
        String[] words = passage.split("\\s+");
        String kept = words.length <= WORDS ? passage : String.join(" ", List.of(words).subList(0, WORDS)) + "…";
        return kept.length() <= CHARACTERS ? kept : kept.substring(0, CHARACTERS - 1) + "…";
    }

    /** A text without white space or marks, which remembers where they stood between two words. */
    private record Compact(String characters, BitSet gaps) {

        static Compact of(String text) {
            StringBuilder kept = new StringBuilder();
            BitSet gaps = new BitSet();
            String composed = Normalizer.normalize(text, Normalizer.Form.NFC);
            for (int index = 0; index < composed.length(); index++) {
                char character = composed.charAt(index);
                if (Character.isWhitespace(character) || Character.isSpaceChar(character) || MARKS.indexOf(character) >= 0) {
                    gaps.set(kept.length());
                } else {
                    kept.append(character);
                }
            }
            return new Compact(kept.toString(), gaps);
        }

        boolean hasWords() {
            return characters.chars().anyMatch(Character::isLetterOrDigit);
        }

        boolean contains(Compact wanted) {
            for (int at = characters.indexOf(wanted.characters); at >= 0; at = characters.indexOf(wanted.characters, at + 1)) {
                if (isEdge(at) && isEdge(at + wanted.characters.length())) {
                    return true;
                }
            }
            return false;
        }

        // Not in the middle of a word.
        private boolean isEdge(int at) {
            return at == 0 || at == characters.length() || gaps.get(at)
                    || !Character.isLetterOrDigit(characters.charAt(at - 1))
                    || !Character.isLetterOrDigit(characters.charAt(at));
        }
    }
}
