package com.hoangluongtran0309.releaseflow.release;

import java.text.MessageFormat;
import java.util.List;
import java.util.Locale;
import java.util.ResourceBundle;

/**
 * The heading ReleaseFlow writes as a note's first line, for a destination that shows the
 * release's name itself, as the title of a page does.
 */
public final class ReleaseNoteHeading {

    // The languages the note's own labels are written in; any other note reads as English.
    private static final List<Locale> LANGUAGES = List.of(Locale.ENGLISH, Locale.forLanguageTag("vi"));

    private ReleaseNoteHeading() {
    }

    /**
     * The note without its first line when that line is the heading ReleaseFlow writes for this
     * version, in either language. Any other first line is a person's and stays, and so does a
     * heading with nothing after it.
     */
    public static String removedFrom(String note, String version) {
        int end = note.indexOf('\n');
        if (end < 0) {
            return note;
        }
        String first = note.substring(0, end).stripTrailing();
        String rest = note.substring(end + 1);
        boolean own = LANGUAGES.stream().anyMatch(language -> first.equals(of(version, language)));
        return own && !rest.isBlank() ? rest.replaceFirst("^(?:[ \\t]*\\R)+", "") : note;
    }

    private static String of(String version, Locale language) {
        String title = ResourceBundle.getBundle(ReleaseNoteDigest.BUNDLE, language,
                ResourceBundle.Control.getNoFallbackControl(ResourceBundle.Control.FORMAT_PROPERTIES)).getString("title");
        return "# " + new MessageFormat(title, language).format(new Object[]{ReleaseNoteMarkdown.escape(version)});
    }
}
