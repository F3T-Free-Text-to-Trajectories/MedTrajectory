package uk.ac.kcl.medtraj.core.analytics;

import uk.ac.kcl.medtraj.core.analytics.CohortSummary.Count;
import uk.ac.kcl.medtraj.core.analytics.CohortSummary.Row;
import uk.ac.kcl.medtraj.core.model.DrugClasses;
import uk.ac.kcl.medtraj.core.model.OntologyConcept;
import uk.ac.kcl.medtraj.core.model.ResponseCategory;
import uk.ac.kcl.medtraj.core.model.DiscontinuationReason;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;

/** Aggregates patient trajectories into a suppressed, population-level {@link CohortSummary}. */
public final class CohortAnalyzer {

    private final AnalyticsConfig cfg;
    private final int k;

    public CohortAnalyzer(AnalyticsConfig cfg) {
        this.cfg = cfg;
        this.k = cfg.suppressionThreshold();
    }

    private Count count(long n) {
        return Count.of(n, k);
    }

    public CohortSummary summarise(List<PatientTrajectory> trajectories, Collection<OntologyConcept> scope) {
        Map<String, OntologyConcept> concepts = new LinkedHashMap<>();
        for (OntologyConcept c : scope) concepts.put(c.id(), c);

        int exposed = 0;
        Map<String, Set<String>> patientsByDrug = new HashMap<>();
        Map<String, Integer> episodesByDrug = new HashMap<>();
        Map<String, List<Long>> durationsByDrug = new HashMap<>();
        Map<String, Map<ResponseCategory, Set<String>>> responsesByDrug = new HashMap<>();
        Map<String, Map<String, Set<String>>> sideEffectsByDrug = new HashMap<>();
        Map<String, Set<String>> stoppedAdverse = new HashMap<>();
        Map<String, Set<String>> stoppedIneffective = new HashMap<>();
        Map<String, Set<String>> patientsByClass = new TreeMap<>();
        Map<String, Set<String>> patientsBySideEffect = new TreeMap<>();

        Set<String> apPoly = new HashSet<>();
        Set<String> psyPoly = new HashSet<>();
        List<Long> apPolyDays = new ArrayList<>();
        List<Long> psyPolyDays = new ArrayList<>();
        Map<String, Set<String>> combos = new HashMap<>();

        Map<TreatmentPattern.Type, Set<String>> patternPatients = new LinkedHashMap<>();
        Set<String> withFailure = new HashSet<>();
        Map<String, Set<String>> transitions = new HashMap<>();
        Map<String, String[]> transitionNames = new HashMap<>();
        Map<String, Set<String>> firstLine = new TreeMap<>();
        Map<String, Integer> trialDist = new TreeMap<>();

        int trs = 0, cloz = 0, clozAfter = 0, trsNoCloz = 0;
        List<Long> delays = new ArrayList<>();

        for (PatientTrajectory t : trajectories) {
            String pid = t.patientId();
            if (!t.episodes().isEmpty()) exposed++;
            for (MedicationEpisode e : t.episodes()) {
                String id = e.conceptId();
                patientsByDrug.computeIfAbsent(id, x -> new HashSet<>()).add(pid);
                episodesByDrug.merge(id, 1, Integer::sum);
                durationsByDrug.computeIfAbsent(id, x -> new ArrayList<>()).add(e.durationDays());
                patientsByClass.computeIfAbsent(e.drugClass(), x -> new HashSet<>()).add(pid);
                for (MedicationEpisode.DatedResponse r : e.responses()) {
                    responsesByDrug.computeIfAbsent(id, x -> new HashMap<>())
                            .computeIfAbsent(r.response(), x -> new HashSet<>()).add(pid);
                }
                for (String se : e.sideEffects()) {
                    sideEffectsByDrug.computeIfAbsent(id, x -> new HashMap<>())
                            .computeIfAbsent(se, x -> new HashSet<>()).add(pid);
                    patientsBySideEffect.computeIfAbsent(se, x -> new HashSet<>()).add(pid);
                }
                if (e.discontinuationReason() == DiscontinuationReason.ADVERSE_EFFECT) {
                    stoppedAdverse.computeIfAbsent(id, x -> new HashSet<>()).add(pid);
                }
                if (e.discontinuationReason() == DiscontinuationReason.INEFFECTIVE) {
                    stoppedIneffective.computeIfAbsent(id, x -> new HashSet<>()).add(pid);
                }
            }
            for (PolypharmacyPeriod p : t.polypharmacy()) {
                if (p.type() == PolypharmacyPeriod.Type.ANTIPSYCHOTIC) {
                    apPoly.add(pid);
                    apPolyDays.add(p.durationDays());
                    combos.computeIfAbsent(String.join(" + ", p.conceptNames()), x -> new HashSet<>()).add(pid);
                } else {
                    psyPoly.add(pid);
                    psyPolyDays.add(p.durationDays());
                }
            }
            for (TreatmentPattern p : t.patterns()) {
                patternPatients.computeIfAbsent(p.type(), x -> new HashSet<>()).add(pid);
                if (p.type().isFailure()) withFailure.add(pid);
                if (p.fromConceptId() != null && p.toConceptId() != null) {
                    String key = p.fromConceptId() + "→" + p.toConceptId();
                    transitions.computeIfAbsent(key, x -> new HashSet<>()).add(pid);
                    transitionNames.put(key, new String[]{p.fromConceptId(), p.fromConceptName(),
                            p.toConceptId(), p.toConceptName()});
                }
            }
            PatientTrajectory.Metrics m = t.metrics();
            if (m.firstAntipsychotic() != null) {
                firstLine.computeIfAbsent(m.firstAntipsychotic(), x -> new HashSet<>()).add(pid);
            }
            String bucket = m.antipsychoticTrials() >= 4 ? "4+" : String.valueOf(m.antipsychoticTrials());
            trialDist.merge(bucket, 1, Integer::sum);
            if (m.trsCriteriaDate() != null) trs++;
            if (m.clozapineStartDate() != null) cloz++;
            if (m.clozapineDelayDays() != null) {
                clozAfter++;
                delays.add(m.clozapineDelayDays());
            }
            if (m.trsCriteriaDate() != null && m.clozapineStartDate() == null) trsNoCloz++;
        }

        Function<String, String> nameOf = id -> concepts.containsKey(id) ? concepts.get(id).name() : id;

        List<CohortSummary.DrugStat> drugs = new ArrayList<>();
        for (Map.Entry<String, Set<String>> en : patientsByDrug.entrySet()) {
            String id = en.getKey();
            Map<String, Count> resp = new LinkedHashMap<>();
            for (ResponseCategory rc : ResponseCategory.values()) {
                Set<String> s = responsesByDrug.getOrDefault(id, Map.of()).getOrDefault(rc, Set.of());
                resp.put(rc.name(), count(s.size()));
            }
            List<Row> ses = topRows(sideEffectsByDrug.getOrDefault(id, Map.of()), x -> x, 6);
            OntologyConcept c = concepts.get(id);
            drugs.add(new CohortSummary.DrugStat(id, nameOf.apply(id),
                    c == null ? DrugClasses.OTHER : c.drugClass(),
                    count(en.getValue().size()), count(episodesByDrug.getOrDefault(id, 0)),
                    medianSuppressed(durationsByDrug.get(id), en.getValue().size()), resp, ses,
                    count(stoppedAdverse.getOrDefault(id, Set.of()).size()),
                    count(stoppedIneffective.getOrDefault(id, Set.of()).size())));
        }
        drugs.sort(Comparator.comparingInt((CohortSummary.DrugStat d) -> -rawSize(patientsByDrug.get(d.conceptId())))
                .thenComparing(CohortSummary.DrugStat::name));

        List<Row> patterns = new ArrayList<>();
        for (TreatmentPattern.Type type : TreatmentPattern.Type.values()) {
            Set<String> s = patternPatients.getOrDefault(type, Set.of());
            patterns.add(new Row(type.name(), label(type), count(s.size())));
        }

        List<CohortSummary.Transition> sw = transitions.entrySet().stream()
                .sorted(Comparator.comparingInt((Map.Entry<String, Set<String>> e) -> -e.getValue().size())
                        .thenComparing(Map.Entry::getKey))
                .limit(20)
                .map(e -> {
                    String[] n = transitionNames.get(e.getKey());
                    return new CohortSummary.Transition(n[0], n[1], n[2], n[3], count(e.getValue().size()));
                }).toList();

        List<Row> trialRows = new ArrayList<>();
        for (String b : List.of("0", "1", "2", "3", "4+")) {
            trialRows.add(new Row(b, b + (b.equals("1") ? " antipsychotic" : " antipsychotics"),
                    count(trialDist.getOrDefault(b, 0))));
        }

        return new CohortSummary(k,
                count(trajectories.size()),
                count(exposed),
                drugs,
                topRows(patientsByClass, x -> x, 20),
                new CohortSummary.Polypharmacy(count(apPoly.size()), medianSuppressed(apPolyDays, apPoly.size()),
                        count(psyPoly.size()), medianSuppressed(psyPolyDays, psyPoly.size()),
                        topRows(combos, x -> x, 8)),
                patterns,
                count(withFailure.size()),
                new CohortSummary.TreatmentResistance(count(trs), count(cloz), count(clozAfter),
                        medianSuppressed(delays, clozAfter), count(trsNoCloz)),
                sw,
                topRows(firstLine, nameOf, 15),
                trialRows,
                topRows(patientsBySideEffect, x -> x, 15),
                cfg);
    }

    private static int rawSize(Set<String> s) {
        return s == null ? 0 : s.size();
    }

    private List<Row> topRows(Map<String, Set<String>> map, Function<String, String> label, int limit) {
        return map.entrySet().stream()
                .sorted(Comparator.comparingInt((Map.Entry<String, Set<String>> e) -> -e.getValue().size())
                        .thenComparing(Map.Entry::getKey))
                .limit(limit)
                .map(e -> new Row(e.getKey(), label.apply(e.getKey()), count(e.getValue().size())))
                .toList();
    }

    /** Median, withheld when the number of contributing patients would itself be suppressed. */
    private Integer medianSuppressed(List<Long> values, int contributingPatients) {
        if (values == null || values.isEmpty()) return null;
        if (k > 0 && contributingPatients < k) return null;
        List<Long> s = values.stream().sorted().toList();
        int n = s.size();
        double med = n % 2 == 1 ? s.get(n / 2) : (s.get(n / 2 - 1) + s.get(n / 2)) / 2.0;
        return (int) Math.round(med);
    }

    public static String label(TreatmentPattern.Type type) {
        return switch (type) {
            case FAILURE_INEFFECTIVE -> "Treatment failure: inadequate response";
            case FAILURE_INTOLERANCE -> "Treatment failure: intolerance";
            case FAILURE_MIXED -> "Treatment failure: response and tolerability";
            case SWITCH_NON_ADHERENCE -> "Switch after non-adherence";
            case SWITCH_UNSPECIFIED -> "Switch, reason not documented";
            case TRS_CRITERIA_MET -> "Treatment-resistance criteria met";
            case CLOZAPINE_STARTED -> "Clozapine started";
        };
    }
}
