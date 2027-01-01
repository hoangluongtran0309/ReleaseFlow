package com.hoangluongtran0309.releaseflow.translation;

/**
 * One text's stored translation in the two wordings a note may print (ADR-0049, amended
 * 2027-01-01): DeepL's answer as the cache keeps it, which a note written before a repair existed
 * prints, and that answer with the source's forms restored (ADR-0040).
 */
public record StoredAnswer(String raw, String repaired) {
}
