package uk.ac.kcl.medtraj.core.analytics;

import uk.ac.kcl.medtraj.core.model.Adherence;
import uk.ac.kcl.medtraj.core.model.Certainty;
import uk.ac.kcl.medtraj.core.model.ClinicalNote;
import uk.ac.kcl.medtraj.core.model.DiscontinuationReason;
import uk.ac.kcl.medtraj.core.model.MedicationAction;
import uk.ac.kcl.medtraj.core.model.MedicationMention;
import uk.ac.kcl.medtraj.core.model.OntologyConcept;
import uk.ac.kcl.medtraj.core.model.ResponseCategory;
import uk.ac.kcl.medtraj.core.model.SideEffectFinding;
import uk.ac.kcl.medtraj.core.model.StructuredMedication;

import java.time.LocalDate;
import java.util.List;

/** A dated piece of evidence about a patient's exposure to one medication. */
public record MedicationObservation(String patientId,
                                    String conceptId,
                                    String conceptName,
                                    String drugClass,
                                    LocalDate date,
                                    Source source,
                                    MedicationAction action,
                                    Certainty certainty,
                                    ResponseCategory response,
                                    Adherence adherence,
                                    DiscontinuationReason discontinuationReason,
                                    List<String> sideEffects,
                                    String dose,
                                    Double doseValue,
                                    String doseUnit,
                                    String docId,
                                    String evidence,
                                    double confidence,
                                    Integer mentionStart,
                                    List<String> afterStop) {

    public enum Source { STRUCTURED, NOTE }

    public MedicationObservation {
        sideEffects = sideEffects == null ? List.of() : List.copyOf(sideEffects);
        afterStop = afterStop == null ? List.of() : List.copyOf(afterStop);
        action = action == null ? MedicationAction.MENTION : action;
        certainty = certainty == null ? Certainty.CURRENT : certainty;
    }

    /** Without the mention's position in its note (structured records, tests). */
    public MedicationObservation(String patientId, String conceptId, String conceptName, String drugClass, LocalDate date,
                                 Source source, MedicationAction action, Certainty certainty, ResponseCategory response,
                                 Adherence adherence, DiscontinuationReason discontinuationReason, List<String> sideEffects,
                                 String dose, Double doseValue, String doseUnit, String docId, String evidence,
                                 double confidence) {
        this(patientId, conceptId, conceptName, drugClass, date, source, action, certainty, response, adherence,
                discontinuationReason, sideEffects, dose, doseValue, doseUnit, docId, evidence, confidence, null, List.of());
    }

    public static MedicationObservation fromMention(String patientId, LocalDate date, String docId, MedicationMention m) {
        return new MedicationObservation(patientId, m.conceptId(), m.conceptName(), m.drugClass(), date, Source.NOTE,
                m.action(), m.certainty(), m.response(), m.adherence(), m.discontinuationReason(),
                m.assertedSideEffects().stream().map(SideEffectFinding::name).distinct().toList(),
                m.dose(), m.doseValue(), m.doseUnit(), docId, m.evidence(), m.confidence(), m.start(),
                m.afterStop().stream().map(uk.ac.kcl.medtraj.core.model.AfterStopFinding::label).distinct().toList());
    }

    public static MedicationObservation fromMention(ClinicalNote note, MedicationMention m) {
        return fromMention(note.patientId(), note.date(), note.docId(), m);
    }

    public static MedicationObservation fromStructured(StructuredMedication r, OntologyConcept c) {
        return new MedicationObservation(r.patientId(), c.id(), c.name(), c.drugClass(), r.date(), Source.STRUCTURED,
                MedicationAction.MENTION, Certainty.CURRENT, null, null, null, List.of(),
                r.dose(), null, null, r.recordId(), r.rawDrug(), 1.0);
    }
}
