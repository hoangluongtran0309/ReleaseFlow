package com.hoangluongtran0309.releaseflow.release;

import com.hoangluongtran0309.releaseflow.translation.TranslationService;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads an AI's answer to a term check and keeps only what the texts bear out (ADR-0049, amended
 * 2027-01-01). A wrong citation costs itself, not its term: a term stays while at least two
 * different forms of it remain, across at least two texts. This proves that a term and its forms
 * occur in the texts cited, not that a form translates the term.
 */
final class TermCheckAnswer {

    static final int MAX_TERMS = 30;
    static final int MAX_FORMS = 4;
    static final int MAX_CITATIONS = 5;

    // Scripts that separate words, where a match must not begin or end inside one. Korean, Arabic,
    // and Hebrew attach particles to a word; Japanese, Chinese, and Thai put no space between words.
    private static final String WORD = "\\p{Nd}[\\p{L}&&[\\p{IsLatin}\\p{IsGreek}\\p{IsCyrillic}]]";
    private static final String NOT_AFTER_WORD = "(?<![" + WORD + "\\p{M}])";
    private static final String NOT_BEFORE_WORD = "(?![" + WORD + "\\p{M}])";
    private static final Pattern BEGINS_IN_WORD = Pattern.compile("^[" + WORD + "]");
    private static final Pattern ENDS_IN_WORD = Pattern.compile("[" + WORD + "]\\p{M}*$");
    private static final Pattern WHITE_SPACE = Pattern.compile("\\s+");
    private static final Pattern CONSONANT_Y = Pattern.compile("[a-z&&[^aeiou]]y$", Pattern.CASE_INSENSITIVE);
    private static final Pattern CONSONANT_IES = Pattern.compile("[a-z&&[^aeiou]]ies$", Pattern.CASE_INSENSITIVE);

    private final Map<String, Sent> sent = new LinkedHashMap<>();
    private final boolean english;
    private final Map<String, String> glossary;

    private record Sent(int place, TermCheckText text, String source, String translation) {
    }

    /** The terms found, and those the glossary already holds. */
    record Result(TermCheckFindings findings, List<TermCheckLeftOutTerm> leftOut) {
    }

    private TermCheckAnswer(List<TermCheckText> texts, String sourceLanguage, Map<String, String> glossary) {
        for (TermCheckText text : texts) {
            sent.put(text.id(), new Sent(sent.size(), text, NoteWording.composed(text.source()),
                    NoteWording.composed(text.translation())));
        }
        this.english = TranslationService.sameLanguage("en", sourceLanguage);
        // Sorted, so the same glossary always names the same entry.
        this.glossary = new TreeMap<>(glossary);
    }

    /**
     * @param texts    the texts sent, in the order sent
     * @param glossary the pair's glossary as it is now
     * @return what remains of the answer, or nothing when it is not the JSON that was asked for
     */
    static Optional<Result> read(String content, List<TermCheckText> texts, String sourceLanguage,
                                 Map<String, String> glossary, ObjectMapper objectMapper) {
        JsonNode terms;
        try {
            terms = objectMapper.readTree(content).path("terms");
        } catch (JacksonException exception) {
            return Optional.empty();
        }
        return terms.isArray()
                ? Optional.of(new TermCheckAnswer(texts, sourceLanguage, glossary).read(terms))
                : Optional.empty();
    }

    private Result read(JsonNode answer) {
        // A term the answer lists twice is one term, with the forms of both.
        Map<String, List<JsonNode>> forms = new LinkedHashMap<>();
        Map<String, String> wording = new LinkedHashMap<>();
        for (JsonNode item : answer.values()) {
            String term = text(item.path("term"));
            String key = NoteWording.letters(term);
            if (!key.isEmpty()) {
                wording.putIfAbsent(key, term);
                forms.computeIfAbsent(key, ignored -> new ArrayList<>()).addAll(item.path("forms").values());
            }
        }
        List<TermCheckTerm> kept = new ArrayList<>();
        List<TermCheckLeftOutTerm> leftOut = new ArrayList<>();
        for (Map.Entry<String, String> term : wording.entrySet()) {
            check(term.getValue(), forms.get(term.getKey())).ifPresent(found -> held(term.getValue(), found.term())
                    .ifPresentOrElse(entry -> leftOut.add(new TermCheckLeftOutTerm(found.term(), entry)), () -> {
                        if (kept.size() < MAX_TERMS) {
                            kept.add(found);
                        }
                    }));
        }
        Set<String> cited = new LinkedHashSet<>();
        kept.forEach(term -> term.forms().forEach(form -> cited.addAll(form.texts())));
        return new Result(new TermCheckFindings(
                sent.values().stream().map(Sent::text).filter(text -> cited.contains(text.id())).toList(),
                kept), leftOut);
    }

    // The term as the texts write it, with what is left of its forms, or nothing.
    private Optional<TermCheckTerm> check(String term, List<JsonNode> answered) {
        Pattern own = pattern(term);
        List<Pattern> numbers = new ArrayList<>();
        otherNumbers(term).forEach(other -> numbers.add(pattern(other)));

        // Each form by its letters alone, with its wording in each text that bears it out.
        Map<String, Map<String, String>> forms = new LinkedHashMap<>();
        for (JsonNode item : answered) {
            String form = text(item.path("form"));
            String key = NoteWording.letters(form);
            if (key.isEmpty()) {
                continue;
            }
            Pattern written = pattern(form);
            for (JsonNode citation : item.path("texts").values()) {
                Sent text = sent.get(text(citation));
                if (text == null || find(own, text.source()).isEmpty()
                        && numbers.stream().allMatch(other -> find(other, text.source()).isEmpty())) {
                    continue;
                }
                find(written, text.translation()).ifPresent(wording ->
                        forms.computeIfAbsent(key, ignored -> new LinkedHashMap<>()).putIfAbsent(text.text().id(), wording));
            }
        }
        List<TermCheckTerm.Form> kept = new ArrayList<>();
        Set<Sent> cited = new TreeSet<>(Comparator.comparingInt(Sent::place));
        for (Map<String, String> wordings : forms.values().stream().limit(MAX_FORMS).toList()) {
            List<Sent> texts = wordings.keySet().stream().limit(MAX_CITATIONS).map(sent::get)
                    .sorted(Comparator.comparingInt(Sent::place)).toList();
            cited.addAll(texts);
            kept.add(new TermCheckTerm.Form(wordings.get(texts.getFirst().text().id()),
                    texts.stream().map(text -> text.text().id()).toList()));
        }
        if (kept.size() < 2 || cited.size() < 2) {
            return Optional.empty();
        }
        return Optional.of(new TermCheckTerm(written(own, numbers, cited), kept));
    }

    // The first cited text that writes the answer's own number; its other number only when none does.
    private static String written(Pattern own, List<Pattern> numbers, Set<Sent> cited) {
        List<Pattern> patterns = new ArrayList<>(List.of(own));
        patterns.addAll(numbers);
        for (Pattern pattern : patterns) {
            for (Sent text : cited) {
                Optional<String> wording = find(pattern, text.source());
                if (wording.isPresent()) {
                    return wording.get();
                }
            }
        }
        throw new IllegalStateException("A cited text holds its term.");
    }

    private Optional<String> held(String answered, String written) {
        Set<String> spellings = new LinkedHashSet<>();
        for (String term : List.of(written, answered)) {
            spellings.add(comparable(term));
            otherNumbers(term).forEach(other -> spellings.add(comparable(other)));
        }
        for (String spelling : spellings) {
            for (String entry : glossary.keySet()) {
                if (comparable(entry).equals(spelling)) {
                    return Optional.of(entry);
                }
            }
        }
        return Optional.empty();
    }

    /** The term with its last word in its other simple English number; none in another language. */
    private List<String> otherNumbers(String term) {
        if (!english || term.isEmpty()) {
            return List.of();
        }
        Set<String> others = new LinkedHashSet<>();
        if (CONSONANT_IES.matcher(term).find()) {
            others.add(term.substring(0, term.length() - 3) + "y");
        }
        String lower = term.toLowerCase(Locale.ROOT);
        if (lower.endsWith("es") && term.length() > 3) {
            others.add(term.substring(0, term.length() - 2));
        }
        if (lower.endsWith("s") && term.length() > 2) {
            others.add(term.substring(0, term.length() - 1));
        }
        if (CONSONANT_Y.matcher(term).find()) {
            others.add(term.substring(0, term.length() - 1) + "ies");
        }
        others.add(term + "s");
        others.add(term + "es");
        return List.copyOf(others);
    }

    // The words as written, whatever their letter case and the white space between them.
    private static Pattern pattern(String words) {
        StringBuilder regex = new StringBuilder(BEGINS_IN_WORD.matcher(words).find() ? NOT_AFTER_WORD : "");
        String separator = "";
        for (String word : WHITE_SPACE.split(words)) {
            regex.append(separator).append(Pattern.quote(word));
            separator = "\\s+";
        }
        return Pattern.compile(regex.append(ENDS_IN_WORD.matcher(words).find() ? NOT_BEFORE_WORD : "").toString(),
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    // As the text writes it, on one line: a glossary entry has no line break.
    private static Optional<String> find(Pattern pattern, String text) {
        Matcher matcher = pattern.matcher(text);
        return matcher.find() ? Optional.of(WHITE_SPACE.matcher(matcher.group()).replaceAll(" ")) : Optional.empty();
    }

    private static String comparable(String term) {
        return WHITE_SPACE.matcher(NoteWording.composed(term).strip()).replaceAll(" ").toLowerCase(Locale.ROOT);
    }

    private static String text(JsonNode node) {
        return node.isString() ? NoteWording.composed(node.stringValue()).strip() : "";
    }
}
