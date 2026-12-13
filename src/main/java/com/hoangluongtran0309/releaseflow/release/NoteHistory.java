package com.hoangluongtran0309.releaseflow.release;

import com.hoangluongtran0309.releaseflow.automation.CorrectionOffer;
import com.hoangluongtran0309.releaseflow.automation.NoteDeliveries;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * What a published note's page shows of its history (ADR-0046): every revision, newest
 * first, each with its difference from the one before, and every destination with the
 * revision it last received and what the correction form says of it, keyed by rule action.
 */
public record NoteHistory(List<Entry> revisions, List<NoteDeliveries.Delivery> deliveries, int latest,
                          Map<UUID, CorrectionOffer.Standing> standings) {

    /** One revision and its difference from the one before; revision 1 has none. */
    public record Entry(ReleaseNoteRevisionView revision, List<LineDiff.Line> difference) {

        public boolean corrected() {
            return revision.revision() > 1;
        }
    }

    static NoteHistory of(List<ReleaseNoteRevisionView> oldestFirst, List<NoteDeliveries.Delivery> deliveries,
                          Map<UUID, CorrectionOffer.Standing> standings) {
        List<Entry> entries = new ArrayList<>();
        ReleaseNoteRevisionView previous = null;
        for (ReleaseNoteRevisionView revision : oldestFirst) {
            entries.addFirst(new Entry(revision,
                    previous == null ? List.of() : LineDiff.between(previous.content(), revision.content())));
            previous = revision;
        }
        return new NoteHistory(List.copyOf(entries), List.copyOf(deliveries),
                previous == null ? 1 : previous.revision(), Map.copyOf(standings));
    }

    /** Whether a destination still holds an earlier revision than the note's latest. */
    public boolean behind(NoteDeliveries.Delivery delivery) {
        return delivery.revision() < latest;
    }

    /**
     * What the correction form says of a destination (ADR-0046, amended 2026-12-13, part 5).
     * An action of an archived rule, or one its rule no longer holds, is offered nowhere.
     */
    public CorrectionOffer.Standing standing(NoteDeliveries.Delivery delivery) {
        CorrectionOffer.Standing standing = standings.get(delivery.ruleActionId());
        return standing != null ? standing
                : new CorrectionOffer.Standing(delivery.actionType(), false, "ui.releaseNote.correctionGone");
    }
}
