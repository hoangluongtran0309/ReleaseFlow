package com.hoangluongtran0309.releaseflow.change;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Keeps an AI's limitations to what a change says it deliberately does not do yet
 * (ADR-0035). A sentence about the input itself — that something was "not provided" or
 * "not specified" — says nothing about the change, so it is dropped, whatever the prompt
 * asked. So is a sentence that only states the change's scope — that it "does not
 * affect" something or "only affects" another — since scope is what an audience's
 * relevance decides. Only an AI answer is filtered: a person's words stay as written.
 *
 * <p>An audience's headline and body lose remarks about the input the same way, but keep
 * what they say about scope: telling a reader a change does not affect them is their job.
 *
 * <p>That no step is given, such as "No migration step is specified.", is a remark about the
 * input too (#113). It often stands beside a fact, "Deleting old artifacts is logged, and no
 * migration step is specified.", so only the clause that makes it is left out. When unsure, the
 * clause stays: it is left out only when all of it is the remark.
 */
final class Limitations {

    // English and Vietnamese, the languages ReleaseFlow writes its own text in.
    private static final Pattern ABOUT_THE_INPUT = Pattern.compile(
            "\\bnot (provided|specified|detailed|mentioned|described|stated|given|documented|clear)\\b"
                    + "|\\bno (information|details|further details|specifics)\\b|\\bno details? (on|about)\\b"
                    + "|\\b(no|makes no|made no) mention\\b"
                    + "|\\b(does not|doesn't|did not|didn't|do not|don't) mention\\b"
                    + "|\\bunclear\\b"
                    + "|\\b(pull request|merge request|description|summary|evidence|input|issue|ticket)s?"
                    + " (does not|doesn't|did not|didn't|do not|don't)"
                    + " (say|mention|state|specify|describe|explain|include|provide|detail)"
                    + "|không được (cung cấp|nêu|mô tả|nói rõ|đề cập)|không nêu rõ|chưa được nêu|không có thông tin|không rõ"
                    + "|không đề cập",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE
    );
    private static final Pattern ONLY_SCOPE = Pattern.compile(
            "\\b(does not|doesn't|do not|don't|did not|didn't|will not|won't) (affect|impact|change|alter|touch)\\b"
                    + "|\\b(has|have|had) no (impact|effect) on\\b|^no (impact|effect) on\\b"
                    + "|\\b(only affects|only impacts|affects only|impacts only)\\b"
                    + "|\\b(is|are|was|were) not affected\\b|^no\\b.*\\b(is|are|was|were) affected\\b"
                    + "|^no (specific |other )?(changes|modifications)\\b"
                    + "|\\bonly\\b[^.;]*\\b(is|are|was|were|has been|have been|has|have)"
                    + " (changed|altered|updated|modified|introduced|touched|affected)\\b"
                    + "|^no other\\b.*\\b(changed|affected)\\b"
                    + "|\\b(is|are) unchanged\\b|\\bremains? as before\\b"
                    + "|không ảnh hưởng|chỉ ảnh hưởng|không tác động",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE
    );
    private static final int FLAGS = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;
    // Every repetition is bounded, so a long answer can never make the match slow.
    private static final String STEP_KIND = "(?:(?:further|additional|other|required|necessary|needed|specific|special"
            + "|explicit|direct|immediate|manual|separate|customer|user|operator|administrator|operational|migration"
            + "|setup|configuration|deployment|upgrade|rollback|installation|code)(?:,? (?:or|and)|,)? ){0,6}";
    private static final String STEP = "(?:(?:a|an|any) )?" + STEP_KIND
            + "(?:steps?|actions?|instructions?|migrations?|rollbacks?|procedures?|changes?)";
    private static final String STEPS = STEP + "(?: to (?:the|your|any) [\\p{L}-]+)?(?:(?:,| or| and|, or) " + STEP + "){0,3}";
    private static final String GIVEN = "(?:specified|described|given|provided|stated|mentioned|indicated|documented"
            + "|identified|detailed)";
    private static final String INPUT = "(?:change|update|release|issue|ticket|pull request|merge request|description)";
    private static final String SPEAKER = "(?:it|(?:this|the) " + INPUT + ")";
    private static final String WHERE = "(?: here| (?:in|by|for) (?:this|the) " + INPUT
            + "| for (?:customers|users|operators|administrators))?";
    private static final String STEP_VI = "(?:bước|thao tác|hành động|hướng dẫn|thay đổi)"
            + "(?: (?!không |chưa |được )[\\p{L}\\p{M}-]+){0,10}?";
    private static final String GIVEN_VI = "(?:nêu|mô tả|chỉ định|cung cấp|đề cập|nói|ghi)(?: rõ| đến| tới| ra| cụ thể){0,2}";
    private static final String INPUT_VI = "(?:(?:thay đổi|bản cập nhật|bản phát hành|issue|ticket|pull request"
            + "|merge request|mô tả)(?: này)?|nó)";
    private static final String WHERE_VI = "(?: trong " + INPUT_VI + "| cho (?:khách hàng|người dùng|người vận hành|quản trị viên))?";
    // A whole clause that only says no step is given.
    private static final Pattern NO_STEP_GIVEN = Pattern.compile(
            "(?:there (?:is|are) )?no " + STEPS + "(?: (?:is|are|was|were))? " + GIVEN + WHERE
                    + "|(?:the )?" + STEPS + " (?:is|are|was|were) not " + GIVEN + WHERE
                    + "|" + SPEAKER + " (?:does not|doesn't|doesn’t|did not|didn't|didn’t)"
                    + " (?:specify|describe|state|mention|indicate|give|name) " + STEPS + WHERE
                    + "|" + SPEAKER + " (?:specifies|describes|states|mentions|indicates|gives|names) no " + STEPS + WHERE
                    + "|không có " + STEP_VI + " được " + GIVEN_VI + WHERE_VI
                    + "|(?:các )?" + STEP_VI + " (?:không|chưa) được " + GIVEN_VI + WHERE_VI
                    + "|(?:" + INPUT_VI + " )?(?:không|chưa) " + GIVEN_VI + " (?:bất kỳ )?" + STEP_VI,
            FLAGS
    );
    // Beside such a remark, a clause that only names the subject: "This change describes console behavior".
    private static final Pattern ONLY_SUBJECT = Pattern.compile(
            "(?:this|the) " + INPUT + " (?:only )?describes .+|" + INPUT_VI + " (?:chỉ )?mô tả .+", FLAGS);
    private static final Pattern CLAUSE_END = Pattern.compile(
            ";\\s+(?:(?:and|but|và|nhưng)\\s+)?|,\\s+(?:and|but|và|nhưng)\\s+", FLAGS);
    // Words that may start a sentence with a capital. Any other could be a name, such as dbvault.
    private static final Pattern OPENING_WORD = Pattern.compile(
            "(?:a|an|the|this|that|these|those|it|its|they|there|you|your|all|any|each|every|existing|new|old|only|no"
                    + "|other|some|users|operators|customers|administrators|backups|restores|schedules|if|when)"
                    + "|\\p{L}*[\\p{L}&&[^a-zA-Z]][\\p{L}\\p{M}]*");
    private static final Pattern SENTENCE_END = Pattern.compile("(?<=[.!?])\\s+");
    private static final Pattern LIST_MARKER = Pattern.compile("^\\s*([-*+]|\\d+[.)])\\s*$");
    private static final Pattern LIST_ITEM = Pattern.compile("^([-*+]|\\d+[.)])\\s+");
    private static final Pattern LEADING_MARKER = Pattern.compile("^\\s*(?:(?:[-*+]|\\d+[.)])\\s+)?");

    private Limitations() {
    }

    /** The limitations without any sentence about the input or the scope; empty when nothing is left. */
    static String stated(String limitations) {
        return kept(limitations, sentence -> aboutTheInput(sentence)
                || ONLY_SCOPE.matcher(LIST_ITEM.matcher(sentence.strip()).replaceFirst("")).find());
    }

    /** The text without any sentence about the input; empty when nothing is left. */
    static String withoutRemarksOnTheInput(String text) {
        return kept(text, Limitations::aboutTheInput);
    }

    /** The text without any clause that only says no step is given; empty when nothing is left. */
    static String withoutMissingSteps(String text) {
        return kept(text, sentence -> false);
    }

    /** Whether the text talks about the input rather than the change, such as "not provided". */
    static boolean isRemarkOnTheInput(String text) {
        return aboutTheInput(text) || !withoutMissingStep(text).equals(text);
    }

    private static boolean aboutTheInput(String text) {
        return ABOUT_THE_INPUT.matcher(text).find();
    }

    private static String kept(String text, Predicate<String> dropped) {
        List<String> lines = new ArrayList<>();
        for (String line : text.split("\n", -1)) {
            String kept = String.join(" ", Arrays.stream(SENTENCE_END.split(line))
                    .map(Limitations::withoutMissingStep)
                    .filter(sentence -> !sentence.isEmpty())
                    .filter(dropped.negate())
                    .toList());
            if (!kept.isBlank() && !LIST_MARKER.matcher(kept).matches()) {
                lines.add(kept.stripTrailing());
            }
        }
        return String.join("\n", lines).strip();
    }

    /** The sentence without the clauses that only say no step is given; empty when nothing else is left. */
    private static String withoutMissingStep(String sentence) {
        Matcher marker = LEADING_MARKER.matcher(sentence);
        String start = marker.lookingAt() ? marker.group() : "";
        String words = sentence.substring(start.length()).stripTrailing();
        String end = words.isEmpty() || ".!?".indexOf(words.charAt(words.length() - 1)) < 0
                ? "" : words.substring(words.length() - 1);
        words = words.substring(0, words.length() - end.length());

        StringBuilder rest = new StringBuilder();
        boolean onlySubjects = true;
        boolean remarked = false;
        boolean openingLost = false;
        String separator = "";
        int from = 0;
        Matcher split = CLAUSE_END.matcher(words);
        while (from <= words.length()) {
            boolean more = split.find();
            String clause = words.substring(from, more ? split.start() : words.length());
            if (NO_STEP_GIVEN.matcher(clause.strip()).matches()) {
                remarked = true;
                openingLost |= rest.isEmpty();
            } else {
                rest.append(rest.isEmpty() ? "" : separator).append(clause);
                onlySubjects &= ONLY_SUBJECT.matcher(clause.strip()).matches();
            }
            if (!more) {
                break;
            }
            separator = split.group();
            from = split.end();
        }
        if (!remarked) {
            return sentence;
        }
        if (onlySubjects) {
            return start.stripTrailing();
        }
        String left = rest.toString();
        if (openingLost && Character.isLowerCase(left.charAt(0))) {
            if (!OPENING_WORD.matcher(left.split("[\\s,]", 2)[0]).matches()) {
                return sentence;
            }
            left = Character.toUpperCase(left.charAt(0)) + left.substring(1);
        }
        return start + left + end;
    }
}
