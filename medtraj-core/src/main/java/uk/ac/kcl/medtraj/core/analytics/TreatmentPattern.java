package uk.ac.kcl.medtraj.core.analytics;

import java.time.LocalDate;

/** A derived event in a patient's antipsychotic treatment course. */
public record TreatmentPattern(Type type,
                               LocalDate date,
                               String fromConceptId,
                               String fromConceptName,
                               String toConceptId,
                               String toConceptName,
                               String description,
                               double confidence) {

    public enum Type {
        /** Antipsychotic stopped or switched after documented inadequate response. */
        FAILURE_INEFFECTIVE(true),
        /** Antipsychotic stopped or switched because of adverse effects. */
        FAILURE_INTOLERANCE(true),
        /** Both inadequate response and adverse effects documented. */
        FAILURE_MIXED(true),
        /** Switch associated with non-adherence (often to a long-acting injectable). */
        SWITCH_NON_ADHERENCE(false),
        /** Switch with no documented reason. */
        SWITCH_UNSPECIFIED(false),
        /** Second distinct antipsychotic with inadequate response: treatment-resistance criteria met. */
        TRS_CRITERIA_MET(false),
        /** Clozapine started. */
        CLOZAPINE_STARTED(false);

        private final boolean failure;

        Type(boolean failure) {
            this.failure = failure;
        }

        public boolean isFailure() {
            return failure;
        }
    }
}
