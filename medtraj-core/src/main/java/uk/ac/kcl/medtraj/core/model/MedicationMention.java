package uk.ac.kcl.medtraj.core.model;

import java.util.List;

/**
 * One in-scope medication mention extracted from a clinical note, with the attributes
 * associated with it in context. Offsets refer to the original note text.
 */
public record MedicationMention(String conceptId,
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
                                double confidence,
                                String extractor,
                                List<AfterStopFinding> afterStop) {

    public MedicationMention {
        action = action == null ? MedicationAction.MENTION : action;
        certainty = certainty == null ? Certainty.CURRENT : certainty;
        sideEffects = sideEffects == null ? List.of() : List.copyOf(sideEffects);
        afterStop = afterStop == null ? List.of() : List.copyOf(afterStop);
    }

    /** Without anything recorded after a stop. */
    public MedicationMention(String conceptId, String conceptName, String drugClass, String matchedText, int start, int end,
                             String evidence, int evidenceStart, int evidenceEnd, String dose, Double doseValue,
                             String doseUnit, String frequency, String route, MedicationAction action, Certainty certainty,
                             ResponseCategory response, Adherence adherence, DiscontinuationReason discontinuationReason,
                             List<SideEffectFinding> sideEffects, double confidence, String extractor) {
        this(conceptId, conceptName, drugClass, matchedText, start, end, evidence, evidenceStart, evidenceEnd, dose,
                doseValue, doseUnit, frequency, route, action, certainty, response, adherence, discontinuationReason,
                sideEffects, confidence, extractor, List.of());
    }

    /** Side effects that are asserted (not negated). */
    public List<SideEffectFinding> assertedSideEffects() {
        return sideEffects.stream().filter(s -> !s.negated()).toList();
    }

    public Builder toBuilder() {
        return new Builder(this);
    }

    public static Builder builder() {
        return new Builder();
    }

    /** Mutable builder used by the extractors while attributes are being attached. */
    public static final class Builder {
        public String conceptId, conceptName, drugClass, matchedText, evidence, dose, doseUnit, frequency, route, extractor;
        public int start, end, evidenceStart, evidenceEnd;
        public Double doseValue;
        public MedicationAction action;
        public Certainty certainty;
        public ResponseCategory response;
        public Adherence adherence;
        public DiscontinuationReason discontinuationReason;
        public List<SideEffectFinding> sideEffects = new java.util.ArrayList<>();
        public List<AfterStopFinding> afterStop = new java.util.ArrayList<>();
        public double confidence = 0.9;

        Builder() {
        }

        Builder(MedicationMention m) {
            conceptId = m.conceptId;
            conceptName = m.conceptName;
            drugClass = m.drugClass;
            matchedText = m.matchedText;
            start = m.start;
            end = m.end;
            evidence = m.evidence;
            evidenceStart = m.evidenceStart;
            evidenceEnd = m.evidenceEnd;
            dose = m.dose;
            doseValue = m.doseValue;
            doseUnit = m.doseUnit;
            frequency = m.frequency;
            route = m.route;
            action = m.action;
            certainty = m.certainty;
            response = m.response;
            adherence = m.adherence;
            discontinuationReason = m.discontinuationReason;
            sideEffects = new java.util.ArrayList<>(m.sideEffects);
            confidence = m.confidence;
            extractor = m.extractor;
            afterStop = new java.util.ArrayList<>(m.afterStop);
        }

        public MedicationMention build() {
            return new MedicationMention(conceptId, conceptName, drugClass, matchedText, start, end, evidence,
                    evidenceStart, evidenceEnd, dose, doseValue, doseUnit, frequency, route, action, certainty,
                    response, adherence, discontinuationReason, sideEffects, confidence, extractor, afterStop);
        }
    }
}
