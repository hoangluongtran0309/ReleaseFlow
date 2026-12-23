package com.hoangluongtran0309.releaseflow.release;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The words the translated texts behind one language's notes may have left in another language
 * (#112; ADR-0036, amended 2026-12-22), each with the field it was found in. {@code checked} is
 * false when none of those texts was a translation that is checked, and then no note lists
 * anything, not even an empty list.
 */
record NoteForeignWords(boolean checked, List<Found> found) {

    static final NoteForeignWords NOT_CHECKED = new NoteForeignWords(false, List.of());

    NoteForeignWords {
        found = List.copyOf(found);
    }

    /** A word found in the translation of one field: a summary field, a headline, a narrative, or the release summary. */
    record Found(String key, String word) {
    }

    /**
     * What one audience's note lists: the words found in the texts it uses, its summary fields,
     * the release summary, and its own audience's headline and narrative, that its content still
     * holds, in the order the content first holds them and each once, as the answer wrote it.
     * Null when nothing was checked.
     */
    List<String> forNote(String audienceCode, String content) {
        if (!checked) {
            return null;
        }
        String text = Normalizer.normalize(content, Normalizer.Form.NFC);
        Map<Integer, String> byPosition = new TreeMap<>();
        for (Found word : found) {
            if (!usedBy(word.key(), audienceCode)) {
                continue;
            }
            Matcher matcher = Pattern.compile("(?<![\\p{L}\\p{M}\\p{N}])"
                    + Pattern.quote(Normalizer.normalize(word.word(), Normalizer.Form.NFC))
                    + "(?![\\p{L}\\p{M}\\p{N}])").matcher(text);
            if (matcher.find()) {
                byPosition.putIfAbsent(matcher.start(), word.word());
            }
        }
        List<String> listed = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String word : byPosition.values()) {
            if (seen.add(Normalizer.normalize(word, Normalizer.Form.NFC).toLowerCase(Locale.ROOT))) {
                listed.add(word);
            }
        }
        return List.copyOf(listed);
    }

    // Another audience's headline and narrative are not this note's.
    private static boolean usedBy(String key, String audienceCode) {
        if (key.startsWith(ReleaseNoteWriter.NARRATIVE)) {
            return key.equals(ReleaseNoteWriter.NARRATIVE + audienceCode);
        }
        if (key.startsWith(ReleaseNoteWriter.HEADLINE)) {
            return key.equals(ReleaseNoteWriter.HEADLINE + audienceCode);
        }
        return true;
    }
}
