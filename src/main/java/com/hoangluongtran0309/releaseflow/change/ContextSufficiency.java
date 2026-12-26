package com.hoangluongtran0309.releaseflow.change;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Combines the AI's context score with fixed caps for pull requests that plainly say
 * too little. The caps can only lower the score, never raise it.
 */
final class ContextSufficiency {

    static final String DESCRIPTION_MISSING = "DESCRIPTION_MISSING";
    static final String TITLE_TOO_SHORT = "TITLE_TOO_SHORT";
    static final String GENERIC_TITLE = "GENERIC_TITLE";
    /**
     * The AI had too little to say what changed, so its answer gave the change a score and
     * reasons and nothing else, and it is never asked again (ADR-0013, amended 2026-12-25).
     * Only ReleaseFlow records it: the parser drops it from what the AI returns.
     */
    static final String NO_AI_SUMMARY = "NO_AI_SUMMARY";

    private static final Set<String> GENERIC_TITLES = Set.of("fix", "update", "change", "cleanup", "misc", "wip");
    private static final int SHORT_TITLE = 12;
    private static final int SHORT_DESCRIPTION = 160;

    private ContextSufficiency() {
    }

    static ContextAssessment assess(MergedPullRequest pullRequest, int aiScore, List<String> aiReasons, int threshold) {
        Map<String, Integer> caps = caps(pullRequest);
        int score = score(aiScore, cap(caps));
        Set<String> reasons = new LinkedHashSet<>(aiReasons);
        reasons.addAll(caps.keySet());
        return new ContextAssessment(
                score,
                score < threshold ? ContextStatus.INSUFFICIENT : ContextStatus.SUFFICIENT,
                List.copyOf(reasons)
        );
    }

    /** The highest score a pull request can get, whatever the AI says. */
    static int cap(MergedPullRequest pullRequest) {
        return cap(caps(pullRequest));
    }

    /** The AI's score, lowered to the cap. */
    static int score(int aiScore, int cap) {
        return Math.min(Math.clamp(aiScore, 0, 100), cap);
    }

    private static int cap(Map<String, Integer> caps) {
        return caps.values().stream().mapToInt(Integer::intValue).min().orElse(100);
    }

    // Each reason a pull request plainly says too little, with the highest score it leaves.
    private static Map<String, Integer> caps(MergedPullRequest pullRequest) {
        Map<String, Integer> caps = new LinkedHashMap<>();
        String title = pullRequest.title() == null ? "" : pullRequest.title().strip();
        String description = pullRequest.description() == null ? "" : pullRequest.description().strip();
        if (description.isEmpty()) {
            caps.put(DESCRIPTION_MISSING, 30);
        }
        if (title.length() < SHORT_TITLE) {
            caps.put(TITLE_TOO_SHORT, 50);
        }
        if (GENERIC_TITLES.contains(title.toLowerCase(Locale.ROOT)) && description.length() < SHORT_DESCRIPTION) {
            caps.put(GENERIC_TITLE, 40);
        }
        return caps;
    }
}
