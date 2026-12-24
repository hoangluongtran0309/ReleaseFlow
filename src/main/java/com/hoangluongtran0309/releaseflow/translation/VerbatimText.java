package com.hoangluongtran0309.releaseflow.translation;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;

/**
 * What a translation keeps as written, and so is no word of its language: code spans, URLs,
 * paths, file names, flags, identifiers, and the terms given, such as kept terms and fixed
 * target terms. {@link UntranslatedGuard} and {@link ForeignWords} read words through it, so the
 * two never disagree on what a word is.
 */
final class VerbatimText {

    private static final Pattern CODE_SPAN = Pattern.compile("`[^`]*`");
    private static final Pattern URL = Pattern.compile("\\bhttps?://\\S+");
    // A path, a file name, a flag, or an identifier: anything a translation keeps as written.
    private static final Pattern VERBATIM_TOKEN = Pattern.compile("\\S*[/\\\\_=~]\\S*|\\S+\\.\\p{Alnum}\\S*|(?<!\\S)--?\\S+");

    private final List<Pattern> terms;

    VerbatimText(Collection<String> terms) {
        this.terms = terms.stream()
                .filter(term -> !term.isBlank())
                .distinct()
                .sorted(Comparator.comparingInt(String::length).reversed())
                .map(term -> Pattern.compile("(?<![\\p{L}\\p{N}-])" + Pattern.quote(term) + "(?![\\p{L}\\p{N}-])",
                        Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE))
                .toList();
    }

    /** The text with everything kept as written replaced by a space. */
    String strip(String text) {
        String rest = CODE_SPAN.matcher(text).replaceAll(" ");
        rest = URL.matcher(rest).replaceAll(" ");
        rest = VERBATIM_TOKEN.matcher(rest).replaceAll(" ");
        for (Pattern term : terms) {
            rest = term.matcher(rest).replaceAll(" ");
        }
        return rest;
    }

    /** CLI, HTTP, MongoDB, dbVault: written in capitals, or with a capital after the first letter. */
    static boolean verbatimWord(String word) {
        return word.length() > 1 && word.substring(1).chars().anyMatch(Character::isUpperCase);
    }

    static boolean latin(String word) {
        return word.codePoints().allMatch(codePoint -> Character.UnicodeScript.of(codePoint) == Character.UnicodeScript.LATIN);
    }
}
