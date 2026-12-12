package uk.ac.kcl.medtraj.core.analytics;

import uk.ac.kcl.medtraj.core.model.DiscontinuationReason;
import uk.ac.kcl.medtraj.core.model.ResponseCategory;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;

/**
 * A continuous period of exposure to one medication derived from structured records and
 * note mentions. {@code laterOutcomes} counts responses, side effects and stop reasons taken from historical
 * mentions in later notes ("olanzapine was stopped last year due to weight gain"): they add to the outcome of the
 * episode but not to its exposure. {@code afterStop} lists what notes recorded as happening after the course stopped
 * (relapse, improvement, side effects resolving, withdrawal symptoms, new effects): shown with the course, not used in
 * its classification.
 */
public record MedicationEpisode(String patientId,
                                String conceptId,
                                String conceptName,
                                String drugClass,
                                LocalDate start,
                                LocalDate end,
                                boolean startExplicit,
                                EndReason endReason,
                                DiscontinuationReason discontinuationReason,
                                int structuredObservations,
                                int noteObservations,
                                List<String> doses,
                                Double maxDoseValue,
                                String doseUnit,
                                List<DatedResponse> responses,
                                List<String> sideEffects,
                                int nonAdherenceMentions,
                                int laterOutcomes,
                                List<String> afterStop) {

    public enum EndReason { STOPPED, SWITCHED, LAPSED, ONGOING }

    public record DatedResponse(LocalDate date, ResponseCategory response) {
    }

    public long durationDays() {
        return ChronoUnit.DAYS.between(start, end) + 1;
    }

    public boolean overlaps(LocalDate from, LocalDate to) {
        return !start.isAfter(to) && !end.isBefore(from);
    }

    public ResponseCategory lastResponse() {
        return responses.isEmpty() ? null : responses.get(responses.size() - 1).response();
    }

    /** Documented inadequate response (no response or worsening) that was not followed by a good one. */
    public boolean inadequateResponse() {
        if (discontinuationReason == DiscontinuationReason.INEFFECTIVE) return true;
        boolean anyInadequate = responses.stream().anyMatch(r -> r.response().isInadequate());
        ResponseCategory last = lastResponse();
        return anyInadequate && last != ResponseCategory.GOOD;
    }

    public boolean intolerance() {
        return discontinuationReason == DiscontinuationReason.ADVERSE_EFFECT;
    }
}
