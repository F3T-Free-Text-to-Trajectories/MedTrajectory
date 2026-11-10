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
                              Instant extractedAt) {

    public static MentionDocument of(NoteDocument note, int index, MedicationMention m, Instant extractedAt) {
        return new MentionDocument(note.projectId(), note.docId() + "-" + index, note.docId(), note.patientId(),
                note.date(), note.noteType(), m.conceptId(), m.conceptName(), m.drugClass(), m.matchedText(),
                m.start(), m.end(), m.evidence(), m.evidenceStart(), m.evidenceEnd(), m.dose(), m.doseValue(),
                m.doseUnit(), m.frequency(), m.route(), m.action(), m.certainty(), m.response(), m.adherence(),
                m.discontinuationReason(), m.sideEffects(),
                m.assertedSideEffects().stream().map(SideEffectFinding::name).distinct().toList(),
                m.confidence(), m.extractor(), extractedAt);
    }

    public MedicationMention toMention() {
        return new MedicationMention(conceptId, conceptName, drugClass, matchedText, start, end, evidence,
                evidenceStart, evidenceEnd, dose, doseValue, doseUnit, frequency, route, action, certainty, response,
                adherence, discontinuationReason, sideEffects, confidence, extractor);
    }
}
