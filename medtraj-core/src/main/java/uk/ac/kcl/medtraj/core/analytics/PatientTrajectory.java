package uk.ac.kcl.medtraj.core.analytics;

import java.time.LocalDate;
import java.util.List;

/**
 * Everything the tool derives for one (pseudonymised) patient: exposure episodes, the
 * observations behind them, polypharmacy periods and treatment patterns.
 */
public record PatientTrajectory(String patientId,
                                LocalDate firstDate,
                                LocalDate lastDate,
                                List<MedicationEpisode> episodes,
                                List<MedicationObservation> observations,
                                List<PolypharmacyPeriod> polypharmacy,
                                List<TreatmentPattern> patterns,
                                Metrics metrics) {

    /**
     * @param antipsychoticTrials       distinct antipsychotics with at least one episode
     * @param firstAntipsychotic        concept id of the earliest antipsychotic episode
     * @param trsCriteriaDate           date treatment-resistance criteria were first met
     * @param clozapineStartDate        first clozapine episode start
     * @param clozapineDelayDays        days from TRS criteria to clozapine start
     * @param trialsBeforeClozapine     distinct antipsychotics tried before clozapine
     */
    public record Metrics(int antipsychoticTrials,
                          String firstAntipsychotic,
                          LocalDate trsCriteriaDate,
                          LocalDate clozapineStartDate,
                          Long clozapineDelayDays,
                          Integer trialsBeforeClozapine) {
    }
}
