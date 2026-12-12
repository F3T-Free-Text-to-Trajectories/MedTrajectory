package uk.ac.kcl.medtraj.common.search;

import uk.ac.kcl.medtraj.core.model.Adherence;
import uk.ac.kcl.medtraj.core.model.Certainty;
import uk.ac.kcl.medtraj.core.model.DiscontinuationReason;
import uk.ac.kcl.medtraj.core.model.MedicationAction;
import uk.ac.kcl.medtraj.core.model.MedicationMention;
import uk.ac.kcl.medtraj.core.model.ResponseCategory;
import uk.ac.kcl.medtraj.core.model.SideEffectFinding;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** A medication mention as stored in OpenSearch: the core mention plus note context. */
public record MentionDocument(String projectId,
                              String mentionId,
                              String docId,
                              String patientId,
                              LocalDate date,
                              String noteType,
                              String conceptId,
                              String conceptName,
                              String drugClass,
                              String matchedText,
                              int start,
                              int end,
                              String evidence,
                              int evidenceStart,
                              int evidenceEnd,
                              String dose,
                              Double doseValue,
                              String doseUnit,
                              String frequency,
                              String route,
                              MedicationAction action,
                              Certainty certainty,
                              ResponseCategory response,
                              Adherence adherence,
                              DiscontinuationReason discontinuationReason,
                              List<SideEffectFinding> sideEffects,
                              List<String> assertedSideEffects,
                              double confidence,
                              String extractor,
                              Instant extractedAt,
                              /* copied from this earlier note (its docId): left out of trajectories */
                              String copiedFrom,
                              /* the date of the document the text really comes from, when not the note's own */
                              LocalDate sourceDate,
                              /* what was recorded as happening after the drug was stopped */
                              List<uk.ac.kcl.medtraj.core.model.AfterStopFinding> afterStop) {

    /** Mentions stored by an earlier version lack the newer fields: they read as empty, not null. */
    public MentionDocument {
        sideEffects = sideEffects == null ? List.of() : sideEffects;
        assertedSideEffects = assertedSideEffects == null ? List.of() : assertedSideEffects;
        afterStop = afterStop == null ? List.of() : afterStop;
    }

    public static MentionDocument of(NoteDocument note, int index, MedicationMention m, Instant extractedAt) {
        return of(note, index, m, extractedAt, null);
    }

    public static MentionDocument of(NoteDocument note, int index, MedicationMention m, Instant extractedAt,
                                     uk.ac.kcl.medtraj.common.copies.CopyOrigin origin) {
        return new MentionDocument(note.projectId(), note.docId() + "-" + index, note.docId(), note.patientId(),
                note.date(), note.noteType(), m.conceptId(), m.conceptName(), m.drugClass(), m.matchedText(),
                m.start(), m.end(), m.evidence(), m.evidenceStart(), m.evidenceEnd(), m.dose(), m.doseValue(),
                m.doseUnit(), m.frequency(), m.route(), m.action(), m.certainty(), m.response(), m.adherence(),
                m.discontinuationReason(), m.sideEffects(),
                m.assertedSideEffects().stream().map(SideEffectFinding::name).distinct().toList(),
                m.confidence(), m.extractor(), extractedAt,
                origin == null ? null : origin.docId(), origin == null ? null : origin.date(), m.afterStop());
    }

    /** Copied from an earlier note that has the mention itself: not counted again. */
    public boolean copied() {
        return copiedFrom != null;
    }

    /** The date this mention belongs on the timeline: its source document's, if it is a pasted older document. */
    public LocalDate effectiveDate() {
        return sourceDate != null && copiedFrom == null ? sourceDate : date;
    }

    public MedicationMention toMention() {
        return new MedicationMention(conceptId, conceptName, drugClass, matchedText, start, end, evidence,
                evidenceStart, evidenceEnd, dose, doseValue, doseUnit, frequency, route, action, certainty, response,
                adherence, discontinuationReason, sideEffects, confidence, extractor, afterStop);
    }
}
