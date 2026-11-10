package uk.ac.kcl.medtraj.core.analytics;

import java.util.Set;

/**
 * Tunable, project-level assumptions used to derive episodes and patterns. Every
 * parameter is surfaced in the UI and exported with results so that assumptions are
 * transparent and can be reviewed by clinicians, pharmacists and lived-experience advisors.
 *
 * @param maxGapDays                 longest gap between observations still treated as one continuous episode
 * @param graceDays                  exposure assumed after the last observation of a lapsed episode
 * @param polypharmacyMinOverlapDays minimum overlap before concurrent use counts as polypharmacy
 *                                   (shorter overlaps are treated as cross-titration)
 * @param psychotropicThreshold      number of concurrent in-scope medications for psychotropic polypharmacy
 * @param switchWindowDays           maximum gap between stopping one antipsychotic and starting another for a switch
 * @param minTrialsForTrs            inadequate antipsychotic trials needed to meet treatment-resistance criteria
 * @param clozapineConceptIds        concept ids treated as clozapine
 * @param suppressionThreshold       cohort counts between 1 and this value-1 are suppressed (0 disables)
 */
public record AnalyticsConfig(int maxGapDays,
                              int graceDays,
                              int polypharmacyMinOverlapDays,
                              int psychotropicThreshold,
                              int switchWindowDays,
                              int minTrialsForTrs,
                              Set<String> clozapineConceptIds,
                              int suppressionThreshold) {

    public AnalyticsConfig {
        clozapineConceptIds = clozapineConceptIds == null || clozapineConceptIds.isEmpty()
                ? Set.of("clozapine") : Set.copyOf(clozapineConceptIds);
        if (maxGapDays < 1) throw new IllegalArgumentException("maxGapDays must be >= 1");
        if (psychotropicThreshold < 2) throw new IllegalArgumentException("psychotropicThreshold must be >= 2");
    }

    public static AnalyticsConfig defaults() {
        return new AnalyticsConfig(120, 30, 28, 3, 90, 2, Set.of("clozapine"), 10);
    }

    public AnalyticsConfig withSuppressionThreshold(int k) {
        return new AnalyticsConfig(maxGapDays, graceDays, polypharmacyMinOverlapDays, psychotropicThreshold,
                switchWindowDays, minTrialsForTrs, clozapineConceptIds, k);
    }
}
