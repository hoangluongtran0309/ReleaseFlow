package com.hoangluongtran0309.releaseflow.release;

import java.text.Normalizer;
import java.util.Locale;

/** Texts as a term check compares them (ADR-0049, amended 2027-01-01). */
final class NoteWording {

    private NoteWording() {
    }

    static String composed(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFC);
    }

    /**
     * The text's letters, combining marks, and digits alone, composed and in lowercase. An escape, a
     * template's indentation, a line break, and the letter case of a name hide nothing from it.
     */
    static String letters(String text) {
        StringBuilder letters = new StringBuilder(text.length());
        composed(text).codePoints()
                .filter(character -> Character.isLetterOrDigit(character) || isMark(character))
                .forEach(letters::appendCodePoint);
        return letters.toString().toLowerCase(Locale.ROOT);
    }

    private static boolean isMark(int character) {
        int type = Character.getType(character);
        return type == Character.NON_SPACING_MARK || type == Character.COMBINING_SPACING_MARK
                || type == Character.ENCLOSING_MARK;
    }
}
