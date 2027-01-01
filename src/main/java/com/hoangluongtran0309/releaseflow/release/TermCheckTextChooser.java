package com.hoangluongtran0309.releaseflow.release;

import com.hoangluongtran0309.releaseflow.account.OutputLanguageService;
import com.hoangluongtran0309.releaseflow.audience.AudienceTemplate;
import com.hoangluongtran0309.releaseflow.audience.AudienceTemplateRenderException;
import com.hoangluongtran0309.releaseflow.change.ChangeView;
import com.hoangluongtran0309.releaseflow.translation.StoredAnswer;
import com.hoangluongtran0309.releaseflow.translation.TranslatedSubject;
import com.hoangluongtran0309.releaseflow.translation.TranslationService;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Chooses the texts a term check sends: the translations a release's notes in one language print,
 * and no others (ADR-0049, amended 2027-01-01). A text is printed when the note holds it, or when
 * the note's own template prints it, so it is left out only when both say it is not. Only the
 * database is read.
 */
@Component
class TermCheckTextChooser {

    private final TranslationService translationService;
    private final OutputLanguageService outputLanguageService;

    TermCheckTextChooser(TranslationService translationService, OutputLanguageService outputLanguageService) {
        this.translationService = translationService;
        this.outputLanguageService = outputLanguageService;
    }

    /** The languages of the release's notes that its changes were translated into, in the notes' order. */
    List<String> languages(List<ChangeView> changes, List<AudienceReleaseNote> notes) {
        return notes.stream()
                .map(AudienceReleaseNote::getLanguage)
                .distinct()
                .filter(language -> sourceLanguage(changes, language) != null)
                .sorted()
                .toList();
    }

    /**
     * @param changes the release's changes, in its order
     * @param notes   the release's notes, in any language
     * @param latest  the latest revision of each note that has one
     */
    TermCheckTexts choose(Release release, List<ChangeView> changes, List<AudienceReleaseNote> notes,
                          List<ReleaseNoteRevision> latest, IssueStatuses statuses, String language) {
        String sourceLanguage = sourceLanguage(changes, language);
        Map<UUID, ReleaseNoteRevision> revisions = latest.stream()
                .collect(Collectors.toMap(ReleaseNoteRevision::getNoteId, Function.identity()));
        List<Included> included = new ArrayList<>();
        List<String> excluded = new ArrayList<>();
        notes.stream()
                .filter(note -> note.getLanguage().equals(language))
                .sorted(Comparator.comparing(AudienceReleaseNote::getAudienceCode))
                .forEach(note -> {
                    ReleaseNoteRevision revision = revisions.get(note.getId());
                    if (!note.isAutoRerender()
                            || revision != null && revision.getOrigin() == ReleaseNoteRevisionView.Origin.MANUAL) {
                        excluded.add(note.getAudienceName());
                    } else {
                        included.add(new Included(note, NoteWording.letters(note.view(revision).content()),
                                translatedBy(release, revision)));
                    }
                });

        List<Subject> subjects = subjects(release, changes, sourceLanguage);
        Map<Instant, Map<UUID, Map<String, StoredAnswer>>> answers = new HashMap<>();
        for (Included note : included) {
            if (!answers.containsKey(note.translatedBy())) {
                answers.put(note.translatedBy(), translationService.stored(release.getOrganizationId(),
                        subjects.stream().map(Subject::asked).toList(), language, note.translatedBy()));
            }
        }

        Choice choice = new Choice();
        for (Included note : included) {
            for (Subject subject : subjects) {
                if (subject.change() != null) {
                    choice.add(note, subject, printed(note.note(), subject, statuses),
                            answers.get(note.translatedBy()).get(subject.id()));
                }
            }
        }
        // The release's summary comes after every audience's texts.
        for (Included note : included) {
            for (Subject subject : subjects) {
                if (subject.change() == null) {
                    choice.add(note, subject, subject.texts().keySet(), answers.get(note.translatedBy()).get(subject.id()));
                }
            }
        }
        List<TermCheckTexts.LeftOut> leftOut = new ArrayList<>();
        for (Subject subject : subjects) {
            choice.leftOut(subject, leftOut);
        }
        String summaryLanguage = outputLanguageService.outputLanguage(release.getOrganizationId()).tag();
        if (!summaryLanguage.equals(sourceLanguage)) {
            // The Organization writes in another language now, and nothing says which one the summary
            // was written in. With no translation from the texts' language, it was never one to send.
            leftOut.removeIf(text -> text.changeId() == null);
        }
        leftOut.addAll(otherLanguages(changes, sourceLanguage, language));
        return new TermCheckTexts(sourceLanguage, language, choice.texts(), leftOut, excluded, choice.byTemplateOnly.size());
    }

    // The language most of the release's translated changes were written in, the first of them when
    // two are equal, or null when none was translated into this one. They differ only when the
    // Organization changed its output language between the changes.
    static String sourceLanguage(List<ChangeView> changes, String language) {
        Map<String, Integer> written = new LinkedHashMap<>();
        changes.stream()
                .filter(change -> change.neutralSummary() != null && change.contentLanguage() != null)
                .map(ChangeView::contentLanguage)
                .filter(source -> !TranslationService.sameLanguage(source, language))
                .forEach(source -> written.merge(source, 1, Integer::sum));
        String most = null;
        for (Map.Entry<String, Integer> source : written.entrySet()) {
            if (most == null || source.getValue() > written.get(most)) {
                most = source.getKey();
            }
        }
        return most;
    }

    // A published note's translations are those of its publication, or of the revision that was
    // translated again; an approved release's are its latest.
    private static Instant translatedBy(Release release, ReleaseNoteRevision revision) {
        return revision != null && revision.getOrigin() == ReleaseNoteRevisionView.Origin.TRANSLATED
                ? revision.getCreatedAt()
                : release.getPublishedAt();
    }

    static List<Subject> subjects(Release release, List<ChangeView> changes, String sourceLanguage) {
        List<Subject> subjects = new ArrayList<>();
        for (ChangeView change : changes) {
            if (change.neutralSummary() != null && sourceLanguage.equals(change.contentLanguage())) {
                subjects.add(new Subject(change, change.id(), new TreeMap<>(nonBlank(ReleaseNoteWriter.texts(change))),
                        sourceLanguage));
            }
        }
        if (release.getSummary() != null && !release.getSummary().isBlank()) {
            subjects.add(new Subject(null, release.getId(),
                    Map.of(ReleaseNoteWriter.RELEASE_SUMMARY, release.getSummary()), sourceLanguage));
        }
        return subjects;
    }

    private static Map<String, String> nonBlank(Map<String, String> texts) {
        Map<String, String> kept = new HashMap<>(texts);
        kept.values().removeIf(text -> text == null || text.isBlank());
        return kept;
    }

    /**
     * The fields the note's own template prints for one change: the change is rendered once, as the
     * digest would, with a marker of its own in the place of each text. A marker is letters alone,
     * so nothing escapes it, and none is part of another.
     */
    static Set<String> printed(AudienceReleaseNote note, Subject subject, IssueStatuses statuses) {
        ChangeView change = subject.change();
        if (!ReleaseNoteDigest.concerns(change, note.getAudienceCode())) {
            return Set.of();
        }
        Map<String, String> markers = new LinkedHashMap<>();
        subject.texts().keySet().forEach(key -> markers.put(key, "releaseflowmarker" + letters(markers.size()) + "z"));
        Map<String, String> marked = new HashMap<>(ReleaseNoteWriter.texts(change));
        marked.putAll(markers);
        String rendered;
        try {
            rendered = AudienceTemplate.render(note.getTemplateBodySnapshot(), ReleaseNoteDigest.item(
                    ReleaseNoteWriter.translated(change, marked, note.getLanguage()), note.getAudienceCode(), statuses));
        } catch (AudienceTemplateRenderException exception) {
            // The template rendered this note before. Counting a text as printed loses none.
            return markers.keySet();
        }
        return markers.entrySet().stream()
                .filter(marker -> rendered.contains(marker.getValue()))
                .map(Map.Entry::getKey)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    // A number in the letters a to j, so a marker ends where its z is.
    private static String letters(int number) {
        StringBuilder letters = new StringBuilder();
        for (char digit : Integer.toString(number).toCharArray()) {
            letters.append((char) ('a' + digit - '0'));
        }
        return letters.toString();
    }

    private List<TermCheckTexts.LeftOut> otherLanguages(List<ChangeView> changes, String sourceLanguage, String language) {
        List<TermCheckTexts.LeftOut> others = new ArrayList<>();
        for (ChangeView change : changes) {
            if (change.neutralSummary() != null && change.contentLanguage() != null
                    && !sourceLanguage.equals(change.contentLanguage())
                    && !TranslationService.sameLanguage(change.contentLanguage(), language)) {
                new TreeMap<>(nonBlank(ReleaseNoteWriter.texts(change))).keySet().forEach(key -> others.add(
                        leftOut(change, key, TermCheckTexts.Reason.OTHER_SOURCE_LANGUAGE)));
            }
        }
        return others;
    }

    private static TermCheckTexts.LeftOut leftOut(ChangeView change, String key, TermCheckTexts.Reason reason) {
        return change == null
                ? new TermCheckTexts.LeftOut(null, null, null, key, reason)
                : new TermCheckTexts.LeftOut(change.id(), change.reference(), change.title(), key, reason);
    }

    /** One note a check reads, its words as letters alone, and the time its translations are read by. */
    record Included(AudienceReleaseNote note, String letters, Instant translatedBy) {

        /** The wording of an answer the note holds, the repaired one first, or null when it holds neither. */
        String wordingOf(StoredAnswer answer) {
            return holds(answer.repaired()) ? answer.repaired() : holds(answer.raw()) ? answer.raw() : null;
        }

        private boolean holds(String wording) {
            String words = NoteWording.letters(wording);
            return !words.isEmpty() && letters.contains(words);
        }
    }

    /** One change's texts, or the release's own summary, by key. */
    record Subject(ChangeView change, UUID id, Map<String, String> texts, String sourceLanguage) {

        TranslatedSubject asked() {
            return new TranslatedSubject(change == null ? null : id, change == null ? id : null, sourceLanguage, texts);
        }
    }

    private record Field(UUID subjectId, String key) {
    }

    private record Pair(String source, String translation) {
    }

    /** Collects the pairs in order, each once at its first place, and why every other text is not sent. */
    private static final class Choice {

        private final Set<Pair> pairs = new LinkedHashSet<>();
        private final Set<Field> sent = new HashSet<>();
        private final Set<Field> untranslated = new HashSet<>();
        private final Set<Field> translated = new HashSet<>();
        private final Set<Field> byTemplateOnly = new HashSet<>();
        private final Set<UUID> inANote = new HashSet<>();

        void add(Included note, Subject subject, Set<String> printed, Map<String, StoredAnswer> answers) {
            if (subject.change() == null || ReleaseNoteDigest.concerns(subject.change(), note.note().getAudienceCode())) {
                inANote.add(subject.id());
            }
            subject.texts().forEach((key, source) -> {
                Field field = new Field(subject.id(), key);
                StoredAnswer answer = answers.get(key);
                if (answer == null) {
                    if (printed.contains(key)) {
                        untranslated.add(field);
                    }
                    return;
                }
                translated.add(field);
                String wording = note.wordingOf(answer);
                if (wording == null && printed.contains(key)) {
                    wording = answer.repaired();
                    byTemplateOnly.add(field);
                }
                if (wording != null) {
                    pairs.add(new Pair(source, wording));
                    sent.add(field);
                }
            });
        }

        // A translated text no note prints, or a printed one with no translation. A text that is
        // neither, such as a narrative for an audience that gets no note, was never one to send.
        void leftOut(Subject subject, List<TermCheckTexts.LeftOut> leftOut) {
            for (String key : subject.texts().keySet()) {
                Field field = new Field(subject.id(), key);
                if (sent.contains(field)) {
                    continue;
                }
                if (untranslated.contains(field)) {
                    leftOut.add(TermCheckTextChooser.leftOut(subject.change(), key, TermCheckTexts.Reason.NOT_TRANSLATED));
                } else if (translated.contains(field)) {
                    leftOut.add(TermCheckTextChooser.leftOut(subject.change(), key, inANote.contains(subject.id())
                            ? TermCheckTexts.Reason.NOT_PRINTED : TermCheckTexts.Reason.NOT_IN_A_NOTE));
                }
            }
        }

        List<TermCheckText> texts() {
            List<TermCheckText> texts = new ArrayList<>(pairs.size());
            for (Pair pair : pairs) {
                texts.add(new TermCheckText("t" + (texts.size() + 1), pair.source(), pair.translation()));
            }
            return texts;
        }
    }
}
