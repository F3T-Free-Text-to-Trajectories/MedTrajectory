package uk.ac.kcl.medtraj.api.analytics;

import lombok.RequiredArgsConstructor;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;
import org.springframework.stereotype.Service;
import uk.ac.kcl.medtraj.api.analytics.ProjectDataRepository.NoteSummary;
import uk.ac.kcl.medtraj.api.project.ProjectService;
import uk.ac.kcl.medtraj.core.analytics.AnalyticsConfig;
import uk.ac.kcl.medtraj.core.analytics.CohortAnalyzer;
import uk.ac.kcl.medtraj.core.analytics.CohortSummary;
import uk.ac.kcl.medtraj.core.analytics.MedicationEpisode;
import uk.ac.kcl.medtraj.core.analytics.MedicationObservation;
import uk.ac.kcl.medtraj.core.analytics.PatientTrajectory;
import uk.ac.kcl.medtraj.core.analytics.PolypharmacyPeriod;
import uk.ac.kcl.medtraj.core.analytics.TrajectoryBuilder;
import uk.ac.kcl.medtraj.core.analytics.TreatmentPattern;
import uk.ac.kcl.medtraj.core.model.OntologyConcept;
import uk.ac.kcl.medtraj.core.model.SideEffectFinding;

import java.io.IOException;
import java.io.Writer;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Builds patient trajectories, cohort summaries and research-ready exports for a project. */
@Service
@RequiredArgsConstructor
public class AnalyticsService {

    private final ProjectDataRepository data;
    private final ProjectService projects;

    private record Cached(long dataVersion, CohortResponse response) {
    }

    private final Map<Long, Cached> cohortCache = new ConcurrentHashMap<>();

    public record CohortResponse(CohortSummary summary, Instant generatedAt, long dataVersion) {
    }

    public record TrajectoryResponse(PatientTrajectory trajectory, List<NoteSummary> documents) {
    }

    public CohortResponse cohort(Long projectId) {
        long version = projects.dataVersion(projectId);
        Cached cached = cohortCache.get(projectId);
        if (cached != null && cached.dataVersion() == version) return cached.response();
        List<OntologyConcept> scope = projects.scopeConcepts(projectId);
        AnalyticsConfig cfg = projects.config(projectId);
        List<PatientTrajectory> trajectories = buildAll(projectId, scope, cfg);
        CohortSummary summary = new CohortAnalyzer(cfg).summarise(trajectories, scope);
        CohortResponse response = new CohortResponse(summary, Instant.now(), version);
        cohortCache.put(projectId, new Cached(version, response));
        return response;
    }

    public TrajectoryResponse trajectory(Long projectId, String patientId) {
        String key = String.valueOf(projectId);
        List<OntologyConcept> scope = projects.scopeConcepts(projectId);
        AnalyticsConfig cfg = projects.config(projectId);
        List<MedicationObservation> obs = data.observations(key, scope, patientId);
        LocalDate end = data.followUpEnds(key, patientId).get(patientId);
        PatientTrajectory t = new TrajectoryBuilder(cfg).build(patientId, obs, end);
        return new TrajectoryResponse(t, data.patientDocuments(key, patientId));
    }

    private List<PatientTrajectory> buildAll(Long projectId, List<OntologyConcept> scope, AnalyticsConfig cfg) {
        String key = String.valueOf(projectId);
        List<MedicationObservation> obs = data.observations(key, scope, null);
        Map<String, LocalDate> ends = data.followUpEnds(key, null);
        return new TrajectoryBuilder(cfg).buildAll(obs, ends);
    }

    public void evict(Long projectId) {
        cohortCache.remove(projectId);
    }

    // ------------------------------------------------------------------ exports

    public enum ExportKind { EPISODES, PATTERNS, POLYPHARMACY, PATIENTS, MENTIONS }

    /** Writes a research-ready CSV export. Mentions exclude note text; offsets refer to the source note. */
    public void export(Long projectId, ExportKind kind, Writer out) throws IOException {
        List<OntologyConcept> scope = projects.scopeConcepts(projectId);
        AnalyticsConfig cfg = projects.config(projectId);
        try (CSVPrinter csv = new CSVPrinter(out, CSVFormat.DEFAULT)) {
            switch (kind) {
                case EPISODES -> {
                    csv.printRecord("patient_id", "concept_id", "medication", "drug_class", "start_date", "end_date",
                            "duration_days", "start_documented", "end_reason", "discontinuation_reason",
                            "structured_records", "note_mentions", "doses", "max_dose", "dose_unit", "responses",
                            "last_response", "side_effects", "non_adherence_mentions");
                    for (PatientTrajectory t : buildAll(projectId, scope, cfg)) {
                        for (MedicationEpisode e : t.episodes()) {
                            csv.printRecord(e.patientId(), e.conceptId(), e.conceptName(), e.drugClass(), e.start(),
                                    e.end(), e.durationDays(), e.startExplicit(), e.endReason(),
                                    e.discontinuationReason(), e.structuredObservations(), e.noteObservations(),
                                    String.join("|", e.doses()), e.maxDoseValue(), e.doseUnit(),
                                    String.join("|", e.responses().stream().map(r -> r.date() + ":" + r.response()).toList()),
                                    e.lastResponse(), String.join("|", e.sideEffects()), e.nonAdherenceMentions());
                        }
                    }
                }
                case PATTERNS -> {
                    csv.printRecord("patient_id", "date", "pattern", "is_treatment_failure", "from_concept_id",
                            "from_medication", "to_concept_id", "to_medication", "description", "confidence");
                    for (PatientTrajectory t : buildAll(projectId, scope, cfg)) {
                        for (TreatmentPattern p : t.patterns()) {
                            csv.printRecord(t.patientId(), p.date(), p.type(), p.type().isFailure(), p.fromConceptId(),
                                    p.fromConceptName(), p.toConceptId(), p.toConceptName(), p.description(),
                                    p.confidence());
                        }
                    }
                }
                case POLYPHARMACY -> {
                    csv.printRecord("patient_id", "type", "start_date", "end_date", "duration_days", "max_concurrent",
                            "concept_ids", "medications");
                    for (PatientTrajectory t : buildAll(projectId, scope, cfg)) {
                        for (PolypharmacyPeriod p : t.polypharmacy()) {
                            csv.printRecord(t.patientId(), p.type(), p.start(), p.end(), p.durationDays(),
                                    p.maxConcurrent(), String.join("|", p.conceptIds()), String.join("|", p.conceptNames()));
                        }
                    }
                }
                case PATIENTS -> {
                    csv.printRecord("patient_id", "follow_up_start", "follow_up_end", "antipsychotic_trials",
                            "first_antipsychotic", "episodes", "antipsychotic_polypharmacy_days",
                            "treatment_failures", "trs_criteria_date", "clozapine_start_date",
                            "trials_before_clozapine", "clozapine_delay_days");
                    for (PatientTrajectory t : buildAll(projectId, scope, cfg)) {
                        PatientTrajectory.Metrics m = t.metrics();
                        long apPolyDays = t.polypharmacy().stream()
                                .filter(p -> p.type() == PolypharmacyPeriod.Type.ANTIPSYCHOTIC)
                                .mapToLong(PolypharmacyPeriod::durationDays).sum();
                        long failures = t.patterns().stream().filter(p -> p.type().isFailure()).count();
                        csv.printRecord(t.patientId(), t.firstDate(), t.lastDate(), m.antipsychoticTrials(),
                                m.firstAntipsychotic(), t.episodes().size(), apPolyDays, failures, m.trsCriteriaDate(),
                                m.clozapineStartDate(), m.trialsBeforeClozapine(), m.clozapineDelayDays());
                    }
                }
                case MENTIONS -> {
                    csv.printRecord("patient_id", "doc_id", "note_date", "note_type", "concept_id", "medication",
                            "drug_class", "matched_text", "start", "end", "dose", "frequency", "route", "action",
                            "certainty", "response", "adherence", "discontinuation_reason", "side_effects",
                            "negated_side_effects", "confidence", "extractor");
                    List<String> ids = scope.stream().map(OntologyConcept::id).toList();
                    if (!ids.isEmpty()) {
                        data.forEachMention(String.valueOf(projectId), ids, null, m -> {
                            try {
                                csv.printRecord(m.patientId(), m.docId(), m.date(), m.noteType(), m.conceptId(),
                                        m.conceptName(), m.drugClass(), m.matchedText(), m.start(), m.end(), m.dose(),
                                        m.frequency(), m.route(), m.action(), m.certainty(), m.response(),
                                        m.adherence(), m.discontinuationReason(),
                                        String.join("|", m.assertedSideEffects()),
                                        String.join("|", m.sideEffects().stream().filter(SideEffectFinding::negated)
                                                .map(SideEffectFinding::name).toList()),
                                        m.confidence(), m.extractor());
                            } catch (IOException e) {
                                throw new java.io.UncheckedIOException(e);
                            }
                        });
                    }
                }
            }
            csv.flush();
        }
    }
}
