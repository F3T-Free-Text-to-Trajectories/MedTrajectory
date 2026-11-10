package uk.ac.kcl.medtraj.core.analytics;

import java.util.List;
import java.util.Map;

/**
 * Population-level summary of medication patterns for a project. All patient counts are
 * passed through small-number suppression ({@link Count}) before leaving the core.
 */
public record CohortSummary(int suppressionThreshold,
                            Count patients,
                            Count patientsWithExposure,
                            List<DrugStat> drugs,
                            List<Row> drugClasses,
                            Polypharmacy polypharmacy,
                            List<Row> treatmentPatterns,
                            Count patientsWithTreatmentFailure,
                            TreatmentResistance treatmentResistance,
                            List<Transition> switches,
                            List<Row> firstLineAntipsychotic,
                            List<Row> antipsychoticTrialDistribution,
                            List<Row> sideEffects,
                            AnalyticsConfig config) {

    /** A patient count; {@code value} is null when suppressed (1 &le; n &lt; threshold). */
    public record Count(Integer value, boolean suppressed) {
        public static Count of(long n, int threshold) {
            if (threshold > 0 && n > 0 && n < threshold) return new Count(null, true);
            return new Count((int) n, false);
        }
    }

    public record Row(String key, String label, Count patients) {
    }

    public record DrugStat(String conceptId,
                           String name,
                           String drugClass,
                           Count patients,
                           Count episodes,
                           Integer medianEpisodeDays,
                           Map<String, Count> responses,
                           List<Row> sideEffects,
                           Count discontinuedForAdverseEffects,
                           Count discontinuedForInefficacy) {
    }

    public record Polypharmacy(Count antipsychoticPatients,
                               Integer medianAntipsychoticDays,
                               Count psychotropicPatients,
                               Integer medianPsychotropicDays,
                               List<Row> commonAntipsychoticCombinations) {
    }

    public record TreatmentResistance(Count meetingCriteria,
                                      Count startedClozapine,
                                      Count clozapineAfterCriteria,
                                      Integer medianClozapineDelayDays,
                                      Count meetingCriteriaWithoutClozapine) {
    }

    public record Transition(String fromConceptId, String fromName, String toConceptId, String toName, Count patients) {
    }
}
