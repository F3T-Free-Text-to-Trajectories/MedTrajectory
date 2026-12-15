package uk.ac.kcl.medtraj.api.analytics;

import lombok.RequiredArgsConstructor;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;
import org.springframework.stereotype.Service;
import uk.ac.kcl.medtraj.api.analytics.ProjectDataRepository.NoteSummary;
import uk.ac.kcl.medtraj.api.project.ProjectService;
import uk.ac.kcl.medtraj.common.search.MentionDocument;
import uk.ac.kcl.medtraj.core.analytics.AnalyticsConfig;
import uk.ac.kcl.medtraj.core.analytics.CohortAnalyzer;
import uk.ac.kcl.medtraj.core.analytics.CohortSummary;
import uk.ac.kcl.medtraj.core.analytics.CohortTimelines;
import uk.ac.kcl.medtraj.core.model.DrugClasses;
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
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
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

    private record CachedTrajectories(long dataVersion, List<PatientTrajectory> trajectories) {
    }

    private record CachedTimelines(long dataVersion, TimelinesResponse response) {
    }

    private final Map<Long, Cached> cohortCache = new ConcurrentHashMap<>();
    private final Map<Long, CachedTrajectories> trajectoryCache = new ConcurrentHashMap<>();
    private final Map<Long, CachedTimelines> timelineCache = new ConcurrentHashMap<>();

    static final int TIMELINE_SERIES = 7;
    static final int ALIGNED_MONTHS = 36;
    static final int SEQUENCE_LEVELS = 4;

    public record TimelinesResponse(CohortTimelines.Result timelines, Instant generatedAt, long dataVersion) {
    }

    /** Patient filters for the stacked timeline view. */
    public enum PatientFilter { ALL, TRS, CLOZAPINE, POLYPHARMACY, FAILURE }

    public enum PatientSort { PATIENT, FIRST_TREATMENT, TRIALS, FOLLOW_UP, CLOZAPINE_DELAY }

    /** One compact row of the stacked timeline view. */
    public record PatientRow(String patientId, LocalDate firstDate, LocalDate lastDate,
                             LocalDate firstAntipsychoticDate, PatientTrajectory.Metrics metrics,
                             List<RowEpisode> episodes, List<RowPeriod> polypharmacy, List<RowEvent> events) {
    }

    public record RowEpisode(String conceptId, String name, String drugClass, LocalDate start, LocalDate end,
                             String endReason, String lastResponse) {
    }

    public record RowPeriod(String type, LocalDate start, LocalDate end) {
    }

    public record RowEvent(LocalDate date, String type, String description) {
    }

    /**
     * @param drugs  the drugs given their own colour (most patients first); everything else is "other"
     * @param domain earliest and latest dates across the filtered patients, for a shared axis
     */
    public record PatientRowsPage(int total, int page, int size, List<String[]> drugs, LocalDate[] domain,
                                  List<PatientRow> rows) {
    }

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
        List<PatientTrajectory> trajectories = trajectories(projectId, version, scope, cfg);
        CohortSummary summary = new CohortAnalyzer(cfg).summarise(trajectories, scope);
        CohortResponse response = new CohortResponse(summary, Instant.now(), version);
        cohortCache.put(projectId, new Cached(version, response));
        return response;
    }

    /** Cohort-level timelines, suppressed with the project's small-number threshold. */
    public TimelinesResponse timelines(Long projectId) {
        long version = projects.dataVersion(projectId);
        CachedTimelines cached = timelineCache.get(projectId);
        if (cached != null && cached.dataVersion() == version) return cached.response();
        AnalyticsConfig cfg = projects.config(projectId);
        List<PatientTrajectory> ts = trajectories(projectId, version, projects.scopeConcepts(projectId), cfg);
        CohortTimelines.Result r = new CohortTimelines(cfg, TIMELINE_SERIES, ALIGNED_MONTHS, SEQUENCE_LEVELS).compute(ts);
        TimelinesResponse response = new TimelinesResponse(r, Instant.now(), version);
        timelineCache.put(projectId, new CachedTimelines(version, response));
        return response;
    }

    /** Individual (pseudonymised) timelines, filtered, sorted and paged, for analysts. */
    public PatientRowsPage patientRows(Long projectId, PatientFilter filter, PatientSort sort, int page, int size) {
        long version = projects.dataVersion(projectId);
        AnalyticsConfig cfg = projects.config(projectId);
        List<PatientTrajectory> all = trajectories(projectId, version, projects.scopeConcepts(projectId), cfg)
                .stream().filter(t -> !t.episodes().isEmpty()).toList();
        List<PatientTrajectory> ts = all.stream().filter(t -> matches(t, filter)).sorted(comparator(sort)).toList();

        // Colour the drugs most patients in the filtered set received; group the rest.
        Map<String, Set<String>> patientsByDrug = new HashMap<>();
        Map<String, String[]> drugInfo = new HashMap<>();
        for (PatientTrajectory t : ts) {
            for (MedicationEpisode e : t.episodes()) {
                patientsByDrug.computeIfAbsent(e.conceptId(), k -> new HashSet<>()).add(t.patientId());
                drugInfo.putIfAbsent(e.conceptId(), new String[]{e.conceptId(), e.conceptName(), e.drugClass()});
            }
        }
        List<String[]> drugs = patientsByDrug.entrySet().stream()
                .sorted(Comparator.<Map.Entry<String, Set<String>>>comparingInt(en -> -en.getValue().size())
                        .thenComparing(Map.Entry::getKey))
                .limit(TIMELINE_SERIES).map(en -> drugInfo.get(en.getKey())).toList();

        LocalDate min = null;
        LocalDate max = null;
        for (PatientTrajectory t : ts) {
            if (t.firstDate() != null && (min == null || t.firstDate().isBefore(min))) min = t.firstDate();
            for (MedicationEpisode e : t.episodes()) if (e.end() != null && (max == null || e.end().isAfter(max))) max = e.end();
        }
        if (max != null && max.isAfter(LocalDate.now())) max = LocalDate.now();
        int s = Math.max(1, Math.min(size, 200));
        int p = Math.max(0, page);
        List<PatientRow> rows = ts.stream().skip((long) p * s).limit(s).map(AnalyticsService::row).toList();
        return new PatientRowsPage(ts.size(), p, s, drugs, new LocalDate[]{min, max}, rows);
    }

    /** The source system's ID for a stored note or record key ("<project>:<source id>"). */
    static String sourceIdOf(Long projectId, String key) {
        String prefix = projectId + ":";
        return key != null && key.startsWith(prefix) ? key.substring(prefix.length()) : key;
    }

    private static boolean matches(PatientTrajectory t, PatientFilter f) {
        return switch (f) {
            case ALL -> true;
            case TRS -> t.metrics().trsCriteriaDate() != null;
            case CLOZAPINE -> t.metrics().clozapineStartDate() != null;
            case POLYPHARMACY -> t.polypharmacy().stream().anyMatch(x -> x.type() == PolypharmacyPeriod.Type.ANTIPSYCHOTIC);
            case FAILURE -> t.patterns().stream().anyMatch(x -> x.type().isFailure());
        };
    }

    private static Comparator<PatientTrajectory> comparator(PatientSort sort) {
        Comparator<PatientTrajectory> byId = Comparator.comparing(PatientTrajectory::patientId);
        return switch (sort) {
            case PATIENT -> byId;
            case FIRST_TREATMENT -> Comparator.comparing((PatientTrajectory t) -> firstAntipsychotic(t),
                    Comparator.nullsLast(Comparator.naturalOrder())).thenComparing(byId);
            case TRIALS -> Comparator.comparingInt((PatientTrajectory t) -> -t.metrics().antipsychoticTrials())
                    .thenComparing(byId);
            case FOLLOW_UP -> Comparator.comparingLong((PatientTrajectory t) -> t.firstDate() == null || t.lastDate() == null
                    ? 0 : -java.time.temporal.ChronoUnit.DAYS.between(t.firstDate(), t.lastDate())).thenComparing(byId);
            case CLOZAPINE_DELAY -> Comparator.comparing((PatientTrajectory t) -> t.metrics().clozapineDelayDays() == null
                            ? null : -t.metrics().clozapineDelayDays(),
                    Comparator.nullsLast(Comparator.naturalOrder())).thenComparing(byId);
        };
    }

    private static LocalDate firstAntipsychotic(PatientTrajectory t) {
        return t.episodes().stream().filter(e -> DrugClasses.ANTIPSYCHOTIC.equalsIgnoreCase(e.drugClass()))
                .map(MedicationEpisode::start).min(Comparator.naturalOrder()).orElse(null);
    }

    private static PatientRow row(PatientTrajectory t) {
        List<RowEpisode> eps = t.episodes().stream().map(e -> new RowEpisode(e.conceptId(), e.conceptName(),
                e.drugClass(), e.start(), e.end(), e.endReason() == null ? null : e.endReason().name(),
                e.lastResponse() == null ? null : e.lastResponse().name())).toList();
        List<RowPeriod> poly = t.polypharmacy().stream()
                .map(x -> new RowPeriod(x.type().name(), x.start(), x.end())).toList();
        List<RowEvent> events = new java.util.ArrayList<>();
        t.patterns().stream().filter(x -> x.type().isFailure())
                .forEach(x -> events.add(new RowEvent(x.date(), x.type().name(), x.description())));
        if (t.metrics().trsCriteriaDate() != null) {
            events.add(new RowEvent(t.metrics().trsCriteriaDate(), "TRS_CRITERIA", "Treatment-resistance criteria met"));
        }
        return new PatientRow(t.patientId(), t.firstDate(), t.lastDate(), firstAntipsychotic(t), t.metrics(), eps,
                poly, events);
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

    private List<PatientTrajectory> trajectories(Long projectId, long version, List<OntologyConcept> scope,
                                                 AnalyticsConfig cfg) {
        CachedTrajectories cached = trajectoryCache.get(projectId);
        if (cached != null && cached.dataVersion() == version) return cached.trajectories();
        List<PatientTrajectory> ts = List.copyOf(buildAll(projectId, scope, cfg));
        trajectoryCache.put(projectId, new CachedTrajectories(version, ts));
        return ts;
    }

    /** Every patient's trajectory with the project's current scope and settings (cached by data version). */
    public List<PatientTrajectory> allTrajectories(Long projectId) {
        return trajectories(projectId, projects.dataVersion(projectId), projects.scopeConcepts(projectId),
                projects.config(projectId));
    }

    /** In-scope evidence (note mentions not copied from older notes, and structured records), optionally for one patient. */
    public List<MedicationObservation> observations(Long projectId, String patientId) {
        return data.observations(String.valueOf(projectId), projects.scopeConcepts(projectId), patientId);
    }

    public List<NoteSummary> patientDocuments(Long projectId, String patientId) {
        return data.patientDocuments(String.valueOf(projectId), patientId);
    }

    public void evict(Long projectId) {
        cohortCache.remove(projectId);
        trajectoryCache.remove(projectId);
        timelineCache.remove(projectId);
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
                            "last_response", "side_effects", "non_adherence_mentions", "outcomes_from_later_notes", "after_stopping");
                    for (PatientTrajectory t : buildAll(projectId, scope, cfg)) {
                        for (MedicationEpisode e : t.episodes()) {
                            csv.printRecord(e.patientId(), e.conceptId(), e.conceptName(), e.drugClass(), e.start(),
                                    e.end(), e.durationDays(), e.startExplicit(), e.endReason(),
                                    e.discontinuationReason(), e.structuredObservations(), e.noteObservations(),
                                    String.join("|", e.doses()), e.maxDoseValue(), e.doseUnit(),
                                    String.join("|", e.responses().stream().map(r -> r.date() + ":" + r.response()).toList()),
                                    e.lastResponse(), String.join("|", e.sideEffects()), e.nonAdherenceMentions(),
                                    e.laterOutcomes(), String.join("|", e.afterStop()));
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
                    csv.printRecord("patient_id", "note_id", "note_date", "note_type", "concept_id", "medication",
                            "drug_class", "matched_text", "start", "end", "dose", "frequency", "route", "action",
                            "certainty", "response", "adherence", "discontinuation_reason", "side_effects",
                            "negated_side_effects", "confidence", "extractor", "copied_from_note", "source_date",
                            "trajectory_use", "episode_start", "after_stop");
                    List<String> ids = scope.stream().map(OntologyConcept::id).toList();
                    if (!ids.isEmpty()) {
                        // the episodes each mention may count towards, built by the same rules as the trajectories
                        Map<String, List<MedicationEpisode>> episodes = new HashMap<>();
                        for (PatientTrajectory t : buildAll(projectId, scope, cfg)) episodes.put(t.patientId(), t.episodes());
                        data.forEachMention(String.valueOf(projectId), ids, null, m -> {
                            TrajectoryBuilder.Use use = use(m, episodes);
                            try {
                                csv.printRecord(m.patientId(), sourceIdOf(projectId, m.docId()), m.date(), m.noteType(), m.conceptId(),
                                        m.conceptName(), m.drugClass(), m.matchedText(), m.start(), m.end(), m.dose(),
                                        m.frequency(), m.route(), m.action(), m.certainty(), m.response(),
                                        m.adherence(), m.discontinuationReason(),
                                        String.join("|", m.assertedSideEffects()),
                                        String.join("|", m.sideEffects().stream().filter(SideEffectFinding::negated)
                                                .map(SideEffectFinding::name).toList()),
                                        m.confidence(), m.extractor(),
                                        m.copiedFrom() == null ? "" : sourceIdOf(projectId, m.copiedFrom()),
                                        m.sourceDate() == null ? "" : m.sourceDate(),
                                        use == null ? "NOT_COUNTED_COPIED" : use.kind().name(),
                                        use == null || use.episode() == null ? "" : use.episode().start(),
                                        String.join("|", m.afterStop().stream().map(uk.ac.kcl.medtraj.core.model.AfterStopFinding::label).toList()));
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

    /** A mention copied from an earlier note is counted in that note; any other is used as the trajectory uses it. */
    private static TrajectoryBuilder.Use use(MentionDocument m, Map<String, List<MedicationEpisode>> episodes) {
        if (m.copied()) return null;
        MedicationObservation o = MedicationObservation.fromMention(m.patientId(), m.effectiveDate(), m.docId(), m.toMention());
        return TrajectoryBuilder.useOf(episodes.getOrDefault(m.patientId(), List.of()), o);
    }
}
