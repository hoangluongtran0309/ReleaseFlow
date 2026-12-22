package com.hoangluongtran0309.releaseflow.translation;

import java.text.Normalizer;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Words a Vietnamese translation may have left in another language (#112; ADR-0036, amended
 * 2026-12-22), such as "skript" where the rest of a note says "tập lệnh". A word of an answer is
 * listed when it is Latin, is not spelled as a Vietnamese syllable, and is neither in the text
 * DeepL was sent nor in the pair's glossary. It is evidence for reviewers only: nothing is
 * changed, blocked, retried, or asked of a provider.
 *
 * <ul>
 *     <li>What a translation keeps as written is no word: code spans, URLs, paths, file names,
 *     flags, identifiers, and words with a capital after their first letter ({@code API},
 *     {@code PRs}, {@code dbVault}), as {@link VerbatimText} reads them; so are letters touching a
 *     digit ({@code V14}, {@code S3}) and single letters. A word that only begins with a capital,
 *     such as "Skript" at the start of a sentence, is a word like any other.</li>
 *     <li>A word is in the source when a word of the source begins with it, ignoring case:
 *     Vietnamese does not inflect, so DeepL writes "client" for "clients". A word ending in a
 *     consonant and "y" is also in the source when a word of the source begins with its "ies"
 *     form: "proxy" for "proxies".</li>
 *     <li>A syllable is judged in NFC without its tone, so "hoà" and "hòa", composed or not, are
 *     the same syllable. A word is listed as the answer wrote it.</li>
 * </ul>
 */
public final class ForeignWords {

    private static final Pattern WORD = Pattern.compile("(?<![\\p{L}\\p{M}\\p{N}])[\\p{L}\\p{M}]+(?![\\p{L}\\p{M}\\p{N}])");
    private static final Pattern SOURCE_WORD = Pattern.compile("[\\p{L}\\p{M}]+");
    // Grave, acute, tilde, hook above, and dot below: the five tones. A breve, circumflex, or
    // horn is part of the letter and stays.
    private static final Pattern TONE = Pattern.compile("[\\u0300\\u0301\\u0303\\u0309\\u0323]");
    // A word whose plural is its "ies" form: "proxy", "reply".
    private static final Pattern CONSONANT_Y = Pattern.compile(".*[\\p{L}&&[^aeiou]]y");
    // An initial of Vietnamese's, one to three vowels, and a final of its.
    private static final Pattern SYLLABLE = Pattern.compile(
            "(?:ngh|ng|gh|gi|kh|nh|ph|qu|th|tr|ch|[bcdđghklmnprstvx])?[aăâeêioôơuưy]{1,3}(?:ch|ng|nh|[cmnpt])?");

    private final VerbatimText verbatim;

    /** @param glossaryTerms the pair's glossary terms, sources and targets, which a translation may hold */
    ForeignWords(Collection<String> glossaryTerms) {
        this.verbatim = new VerbatimText(glossaryTerms);
    }

    /** Whether translations into this language are checked: Vietnamese, and nothing else. */
    public static boolean checks(String targetLanguage) {
        return Locale.forLanguageTag(targetLanguage).getLanguage().equals("vi");
    }

    /** The words of {@code answer} that may not be Vietnamese, each once and as first written, in order. */
    public List<String> find(String source, String answer) {
        if (answer == null || answer.isBlank()) {
            return List.of();
        }
        Set<String> sourceWords = sourceWords(source);
        Map<String, String> found = new LinkedHashMap<>();
        Matcher matcher = WORD.matcher(verbatim.strip(answer));
        while (matcher.find()) {
            String word = matcher.group();
            String normalized = Normalizer.normalize(word, Normalizer.Form.NFC);
            if (normalized.codePointCount(0, normalized.length()) < 2 || !VerbatimText.latin(normalized)
                    || VerbatimText.verbatimWord(normalized) || vietnamese(normalized)) {
                continue;
            }
            String lower = normalized.toLowerCase(Locale.ROOT);
            if (!inSource(lower, sourceWords)) {
                found.putIfAbsent(lower, word);
            }
        }
        return List.copyOf(found.values());
    }

    /** Whether a word is spelled as a Vietnamese syllable, whatever its tone and wherever its mark sits. */
    static boolean vietnamese(String word) {
        String lower = Normalizer.normalize(word, Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
        String toneless = TONE.matcher(Normalizer.normalize(lower, Normalizer.Form.NFD)).replaceAll("");
        return SYLLABLE.matcher(Normalizer.normalize(toneless, Normalizer.Form.NFC)).matches();
    }

    // "client" for "clients", and "proxy" for "proxies": the singular a source word begins with.
    private static boolean inSource(String word, Set<String> sourceWords) {
        String plural = CONSONANT_Y.matcher(word).matches() ? word.substring(0, word.length() - 1) + "ies" : null;
        return sourceWords.stream().anyMatch(sourceWord -> sourceWord.startsWith(word)
                || plural != null && sourceWord.startsWith(plural));
    }

    private static Set<String> sourceWords(String source) {
        Set<String> words = new HashSet<>();
        if (source == null) {
            return words;
        }
        Matcher matcher = SOURCE_WORD.matcher(Normalizer.normalize(source, Normalizer.Form.NFC));
        while (matcher.find()) {
            words.add(matcher.group().toLowerCase(Locale.ROOT));
        }
        return words;
    }
}
