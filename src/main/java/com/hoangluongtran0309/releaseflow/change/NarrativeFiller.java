package com.hoangluongtran0309.releaseflow.change;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The closing sentence of an AI narrative that only says nothing needs doing (#113; ADR-0035,
 * amended 2026-12-23), such as "No operational changes are required.", left out of the
 * narrative and kept beside it for reviewers. When unsure, the sentence stays:
 *
 * <ul>
 *     <li>Only the body's last sentence, and never its only one.</li>
 *     <li>Only when the whole sentence is a verdict that nothing needs doing, with at most whom or
 *     where it concerns and a condition every new feature meets ("unless you want to use this
 *     feature"). A colon or semicolon followed by more, a comma, "but", "because", or any other
 *     condition keeps it.</li>
 *     <li>A verdict that says "manual", "manually", "immediate", "immediately", or "at this
 *     stage", or their Vietnamese equivalents, carries information and stays.</li>
 *     <li>What changed is not filler: "No product behavior has changed." stays.</li>
 *     <li>Nothing is filtered on a breaking change or one with a migration step.</li>
 * </ul>
 *
 * <p>The rule was measured on gpt-4.1's recorded answers and needs measuring again on another
 * model. Headlines, the neutral summary, limitations, and anything a person wrote are never
 * filtered.
 */
final class NarrativeFiller {

    private static final int FLAGS = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;
    private static final String ADJ = "(?:(?:further|additional|direct|explicit|specific|special|user|operator"
            + "|operational|code|configuration|config|deployment|migration|rollback|other)\\s+)*";
    private static final String NOUN = "(?:action|actions|changes?|interventions?|migration|migrations|rollbacks?"
            + "|steps?|updates?|work)";
    private static final String ONE = ADJ + NOUN;
    private static final String ADJW = "(?:configuration|config|code|operational|deployment|migration)";
    private static final String WHAT = "(?:" + ADJW + " (?:or|and) )?" + ONE + "(?:(?:,| or| and|, or) " + ONE + ")*";
    private static final String THINGS = "(?:your |the |existing |consumer |production |client |local )?(?:own )?"
            + "(?:code|configuration|config|setup|scripts|workflows?|deployments?|deployment|tests|pipelines"
            + "|integrations|usage|api usage|environments?|systems?|installations?|setups?|schedules|backups|users)";
    private static final String THINGS2 = THINGS + "(?: (?:or|and) " + THINGS + ")?";
    private static final String WHO = "(?:users|contributors|operators|support|customers|you|them|administrators"
            + "|developers)";
    private static final String VERDICT = "(?:there (?:is|are) )?no " + WHAT + " (?:(?:to|in|on) " + THINGS2
            + " )?(?:is |are )?(?:required|needed|necessary)"
            + "|no need to (?:change|update|do) anything"
            + "|nothing (?:needs to be done|to do|is required|is needed)"
            + "|you (?:do not|don't|don’t) need to (?:do|change) anything"
            + "|(?:this|the) (?:change|update) (?:does not|doesn't|doesn’t) require any"
            + " (?:action|changes|configuration changes)"
            + "|(?:this|the) (?:change|update) requires no (?:action|changes|configuration changes)"
            + "|không cần (?:thực hiện )?(?:thao tác|hành động|thay đổi) (?:gì|nào)(?: thêm)?"
            + "|không yêu cầu (?:thao tác|hành động|thay đổi) (?:gì|nào)(?: thêm)?";
    private static final String PLACE = "(?: (?:(?:in|to|for|on) " + THINGS2 + "|from " + WHO + "|for " + WHO
            + "|for (?:existing|current) " + THINGS + "|on (?:their|your) part|for this (?:update|change|release)))?";
    private static final String FEATURE = "(?:feature|features|option|options|parameter|parameters|command"
            + "|commands|flag|flags|endpoint|endpoints|field|fields|output format)";
    private static final String IDLE = "(?: unless (?:you|users|customers|they|contributors|operators) wants? to"
            + " (?:use|try|test|adopt|enable|use or test|consume|leverage)"
            + " (?:it|them|this (?:new )?" + FEATURE + "|the (?:new )?" + FEATURE + "|these (?:new )?" + FEATURE + ")"
            + "(?: in (?:your|their) (?:scripts|code|workflows))?)?";
    private static final Pattern FILLER = Pattern.compile("(?:" + VERDICT + ")" + PLACE + IDLE + "[.!]?", FLAGS);
    // Words that make a verdict say something: when, or by whose hand, nothing is needed.
    private static final Pattern INFORMATIVE = Pattern.compile("(?<![\\p{L}\\p{M}])(?:manual|manually|immediate"
            + "|immediately|at this stage|thủ công|ngay|lập tức|tức thì|giai đoạn này|lúc này)(?![\\p{L}\\p{M}])",
            FLAGS);
    private static final Pattern SENTENCE_END = Pattern.compile("(?<=[.!?])\\s+");
    private static final Pattern LIST_ITEM = Pattern.compile("^(?:[-*+•]|\\d+[.)])\\s+");

    private NarrativeFiller() {
    }

    /** A body without its closing filler, and the sentence left out, or null when nothing was. */
    record Filtered(String body, String leftOut) {
    }

    /**
     * Each narrative with its closing filler left out and kept beside it; on a breaking change or
     * one with a migration step, every narrative as it is.
     */
    static Map<String, AudienceNarrative> apply(Map<String, AudienceNarrative> narratives, boolean guarded) {
        if (guarded) {
            return narratives;
        }
        Map<String, AudienceNarrative> filtered = new LinkedHashMap<>();
        narratives.forEach((code, narrative) -> {
            Filtered body = filter(narrative.body());
            filtered.put(code, body.leftOut() == null ? narrative
                    : new AudienceNarrative(narrative.relevance(), narrative.headline(), body.body(), body.leftOut()));
        });
        return filtered;
    }

    /** The body without its closing sentence when that sentence only says nothing needs doing. */
    static Filtered filter(String body) {
        String text = body == null ? "" : body.stripTrailing();
        List<String> lines = text.lines().filter(line -> !line.isBlank()).toList();
        if (lines.isEmpty()) {
            return new Filtered(body, null);
        }
        long sentences = lines.stream().mapToLong(NarrativeFiller::sentenceCount).sum();
        if (sentences < 2) {
            return new Filtered(body, null);
        }
        int lineStart = text.lastIndexOf('\n') + 1;
        String lastLine = text.substring(lineStart);
        // A list marker such as "1." is no sentence of its own.
        int itemStart = markerEnd(lastLine);
        String item = lastLine.substring(itemStart);
        // Where the last sentence of the last line starts.
        int sentenceStart = 0;
        Matcher end = SENTENCE_END.matcher(item);
        while (end.find()) {
            if (end.end() < item.length()) {
                sentenceStart = end.end();
            }
        }
        String sentence = item.substring(sentenceStart).strip();
        if (!FILLER.matcher(sentence).matches() || INFORMATIVE.matcher(sentence).find()) {
            return new Filtered(body, null);
        }
        // The whole line goes when the sentence is all of it, marker included.
        String rest = sentenceStart == 0 ? text.substring(0, lineStart)
                : text.substring(0, lineStart + itemStart + sentenceStart);
        return new Filtered(rest.stripTrailing(), sentence);
    }

    private static int markerEnd(String line) {
        Matcher marker = LIST_ITEM.matcher(line.stripLeading());
        return marker.lookingAt() ? line.length() - line.stripLeading().length() + marker.end() : 0;
    }

    private static long sentenceCount(String line) {
        String item = line.substring(markerEnd(line));
        return SENTENCE_END.splitAsStream(item.strip()).filter(part -> !part.isBlank()).count();
    }
}
