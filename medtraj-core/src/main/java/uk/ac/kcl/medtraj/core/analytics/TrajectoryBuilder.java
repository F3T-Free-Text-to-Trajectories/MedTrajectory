package uk.ac.kcl.medtraj.core.analytics;

import uk.ac.kcl.medtraj.core.analytics.MedicationEpisode.DatedResponse;
import uk.ac.kcl.medtraj.core.analytics.MedicationEpisode.EndReason;
import uk.ac.kcl.medtraj.core.analytics.MedicationObservation.Source;
import uk.ac.kcl.medtraj.core.analytics.TreatmentPattern.Type;
import uk.ac.kcl.medtraj.core.model.Adherence;
import uk.ac.kcl.medtraj.core.model.DiscontinuationReason;
import uk.ac.kcl.medtraj.core.model.DrugClasses;
import uk.ac.kcl.medtraj.core.model.MedicationAction;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * Turns dated observations into exposure episodes, then derives polypharmacy periods and
 * treatment patterns (switches, treatment failure, treatment-resistance proxies).
 */
public final class TrajectoryBuilder {

    private final AnalyticsConfig cfg;

    public TrajectoryBuilder(AnalyticsConfig cfg) {
        this.cfg = cfg;
    }

    /**
     * @param followUpEnd last date with any data for the patient (notes or records); episodes
     *                    still active near this date are treated as ongoing. May be null.
     */
    public PatientTrajectory build(String patientId, List<MedicationObservation> observations, LocalDate followUpEnd) {
        List<MedicationObservation> sorted = observations.stream()
                .sorted(Comparator.comparing(MedicationObservation::date)
                        .thenComparingInt(o -> actionOrder(o.action())))
                .toList();
        LocalDate first = sorted.isEmpty() ? followUpEnd : sorted.get(0).date();
        LocalDate last = sorted.isEmpty() ? followUpEnd : sorted.get(sorted.size() - 1).date();
        if (followUpEnd == null || (last != null && last.isAfter(followUpEnd))) followUpEnd = last;

        List<MedicationEpisode> episodes = buildEpisodes(patientId, sorted, followUpEnd);
        List<PolypharmacyPeriod> poly = new ArrayList<>();
        poly.addAll(polypharmacy(episodes.stream().filter(e -> isAntipsychotic(e.drugClass())).toList(),
                PolypharmacyPeriod.Type.ANTIPSYCHOTIC, 2));
        poly.addAll(polypharmacy(episodes, PolypharmacyPeriod.Type.PSYCHOTROPIC, cfg.psychotropicThreshold()));
        poly.sort(Comparator.comparing(PolypharmacyPeriod::start));

        List<TreatmentPattern> patterns = new ArrayList<>();
        PatientTrajectory.Metrics metrics = treatmentPatterns(episodes, patterns);
        patterns.sort(Comparator.comparing(TreatmentPattern::date));
        return new PatientTrajectory(patientId, first, followUpEnd, episodes, sorted, poly, patterns, metrics);
    }

    private static boolean isAntipsychotic(String drugClass) {
        return DrugClasses.ANTIPSYCHOTIC.equalsIgnoreCase(drugClass);
    }

    private static int actionOrder(MedicationAction a) {
        if (a.opensEpisode()) return 0;
        if (a.closesEpisode()) return 2;
        return 1;
    }

    // ------------------------------------------------------------------------- episodes

    private static final class Acc {
        final MedicationObservation firstObs;
        final LocalDate start;
        final boolean startExplicit;
        LocalDate last;
        int structured, notes, nonAdherence;
        final Set<String> doses = new LinkedHashSet<>();
        Double maxDose;
        String unit;
        final List<DatedResponse> responses = new ArrayList<>();
        final Set<String> sideEffects = new LinkedHashSet<>();
        DiscontinuationReason reason;

        Acc(MedicationObservation o) {
            firstObs = o;
            start = o.date();
            startExplicit = o.action().opensEpisode();
            last = o.date();
            add(o);
        }

        void add(MedicationObservation o) {
            if (o.date().isAfter(last)) last = o.date();
            if (o.source() == Source.STRUCTURED) structured++;
            else notes++;
            if (o.dose() != null && !o.dose().isBlank()) doses.add(o.dose().trim());
            if (o.doseValue() != null && (maxDose == null || o.doseValue() > maxDose)) {
                maxDose = o.doseValue();
                unit = o.doseUnit();
            }
            if (o.response() != null) responses.add(new DatedResponse(o.date(), o.response()));
            sideEffects.addAll(o.sideEffects());
            if (o.adherence() == Adherence.NON_ADHERENT || o.adherence() == Adherence.REFUSED) nonAdherence++;
            if (o.discontinuationReason() != null && o.discontinuationReason() != DiscontinuationReason.UNKNOWN) {
                reason = o.discontinuationReason();
            }
        }

        MedicationEpisode close(String patientId, LocalDate end, EndReason endReason, DiscontinuationReason r) {
            DiscontinuationReason finalReason = null;
            if (endReason == EndReason.STOPPED || endReason == EndReason.SWITCHED) {
                finalReason = r != null && r != DiscontinuationReason.UNKNOWN ? r : reason;
                if (finalReason == null || finalReason == DiscontinuationReason.UNKNOWN) {
                    // No explicit reason in the stopping note: use the last documented response in the trial.
                    DatedResponse last = responses.isEmpty() ? null : responses.get(responses.size() - 1);
                    finalReason = last != null && last.response().isInadequate()
                            ? DiscontinuationReason.INEFFECTIVE : DiscontinuationReason.UNKNOWN;
                }
            }
            return new MedicationEpisode(patientId, firstObs.conceptId(), firstObs.conceptName(), firstObs.drugClass(),
                    start, end.isBefore(start) ? start : end, startExplicit, endReason, finalReason, structured, notes,
                    List.copyOf(doses), maxDose, unit, List.copyOf(responses), List.copyOf(sideEffects), nonAdherence);
        }
    }

    private List<MedicationEpisode> buildEpisodes(String patientId, List<MedicationObservation> sorted,
                                                  LocalDate followUpEnd) {
        Map<String, List<MedicationObservation>> byConcept = new LinkedHashMap<>();
        for (MedicationObservation o : sorted) {
            if (!o.certainty().countsAsExposure() || o.conceptId() == null) continue;
            byConcept.computeIfAbsent(o.conceptId(), k -> new ArrayList<>()).add(o);
        }
        List<MedicationEpisode> episodes = new ArrayList<>();
        for (List<MedicationObservation> obs : byConcept.values()) {
            Acc cur = null;
            for (MedicationObservation o : obs) {
                if (o.action().closesEpisode()) {
                    if (cur == null) {
                        cur = new Acc(o); // stop documented without a known start
                    } else {
                        cur.add(o);
                    }
                    EndReason er = o.action() == MedicationAction.SWITCH_FROM ? EndReason.SWITCHED : EndReason.STOPPED;
                    episodes.add(cur.close(patientId, o.date(), er, o.discontinuationReason()));
                    cur = null;
                    continue;
                }
                if (cur == null) {
                    cur = new Acc(o);
                    continue;
                }
                long gap = ChronoUnit.DAYS.between(cur.last, o.date());
                if (gap > cfg.maxGapDays()) {
                    LocalDate lapsedEnd = cur.last.plusDays(cfg.graceDays());
                    if (!lapsedEnd.isBefore(o.date())) lapsedEnd = o.date().minusDays(1);
                    episodes.add(cur.close(patientId, lapsedEnd, EndReason.LAPSED, null));
                    cur = new Acc(o);
                } else {
                    cur.add(o);
                }
            }
            if (cur != null) {
                long toEnd = followUpEnd == null ? 0 : ChronoUnit.DAYS.between(cur.last, followUpEnd);
                if (toEnd <= cfg.maxGapDays()) {
                    LocalDate end = followUpEnd == null || followUpEnd.isBefore(cur.last) ? cur.last : followUpEnd;
                    episodes.add(cur.close(patientId, end, EndReason.ONGOING, null));
                } else {
                    episodes.add(cur.close(patientId, cur.last.plusDays(cfg.graceDays()), EndReason.LAPSED, null));
                }
            }
        }
        episodes.sort(Comparator.comparing(MedicationEpisode::start).thenComparing(MedicationEpisode::conceptName));
        return episodes;
    }

    // ------------------------------------------------------------------------- polypharmacy

    private List<PolypharmacyPeriod> polypharmacy(List<MedicationEpisode> episodes, PolypharmacyPeriod.Type type,
                                                  int threshold) {
        // Sweep line over day boundaries: +1 at start, -1 the day after end.
        TreeMap<LocalDate, List<int[]>> events = new TreeMap<>();
        for (int i = 0; i < episodes.size(); i++) {
            MedicationEpisode e = episodes.get(i);
            events.computeIfAbsent(e.start(), k -> new ArrayList<>()).add(new int[]{i, 1});
            events.computeIfAbsent(e.end().plusDays(1), k -> new ArrayList<>()).add(new int[]{i, -1});
        }
        Map<String, Integer> active = new LinkedHashMap<>();
        List<PolypharmacyPeriod> out = new ArrayList<>();
        LocalDate periodStart = null;
        Set<String> periodConcepts = new TreeSet<>();
        Map<String, String> names = new LinkedHashMap<>();
        int periodMax = 0;
        for (Map.Entry<LocalDate, List<int[]>> ev : events.entrySet()) {
            for (int[] change : ev.getValue()) {
                MedicationEpisode e = episodes.get(change[0]);
                names.put(e.conceptId(), e.conceptName());
                active.merge(e.conceptId(), change[1], Integer::sum);
                if (active.get(e.conceptId()) <= 0) active.remove(e.conceptId());
            }
            int n = active.size();
            if (n >= threshold) {
                if (periodStart == null) {
                    periodStart = ev.getKey();
                    periodConcepts = new TreeSet<>();
                    periodMax = 0;
                }
                periodConcepts.addAll(active.keySet());
                periodMax = Math.max(periodMax, n);
            } else if (periodStart != null) {
                LocalDate end = ev.getKey().minusDays(1);
                addPeriod(out, type, periodStart, end, periodMax, periodConcepts, names);
                periodStart = null;
            }
        }
        return out;
    }

    private void addPeriod(List<PolypharmacyPeriod> out, PolypharmacyPeriod.Type type, LocalDate start, LocalDate end,
                           int max, Set<String> concepts, Map<String, String> names) {
        long days = ChronoUnit.DAYS.between(start, end) + 1;
        if (days < cfg.polypharmacyMinOverlapDays()) return; // cross-titration, not polypharmacy
        List<String> ids = List.copyOf(concepts);
        out.add(new PolypharmacyPeriod(type, start, end, max, ids, ids.stream().map(names::get).toList()));
    }

    // ------------------------------------------------------------------------- patterns

    private PatientTrajectory.Metrics treatmentPatterns(List<MedicationEpisode> episodes, List<TreatmentPattern> out) {
        List<MedicationEpisode> ap = episodes.stream().filter(e -> isAntipsychotic(e.drugClass()))
                .sorted(Comparator.comparing(MedicationEpisode::start)).toList();
        if (ap.isEmpty()) return new PatientTrajectory.Metrics(0, null, null, null, null, null);

        // Failures paired with the date inadequate response was last documented in that trial.
        record Failure(TreatmentPattern pattern, LocalDate evidenceDate) {
        }
        List<Failure> failures = new ArrayList<>();
        for (MedicationEpisode e : ap) {
            if (e.endReason() == EndReason.ONGOING) continue;
            MedicationEpisode next = ap.stream()
                    .filter(f -> !f.conceptId().equals(e.conceptId()))
                    .filter(f -> f.start().isAfter(e.start()))
                    .filter(f -> !f.start().isAfter(e.end().plusDays(cfg.switchWindowDays())))
                    .filter(f -> f.end().isAfter(e.end()))
                    .min(Comparator.comparing(MedicationEpisode::start))
                    .orElse(null);

            boolean ineffective = e.inadequateResponse();
            boolean explicitIntolerance = e.intolerance();
            boolean inferredIntolerance = !explicitIntolerance && !ineffective && !e.sideEffects().isEmpty()
                    && (e.discontinuationReason() == null || e.discontinuationReason() == DiscontinuationReason.UNKNOWN)
                    && e.endReason() != EndReason.LAPSED;
            boolean intolerant = explicitIntolerance || inferredIntolerance;
            boolean nonAdherence = e.discontinuationReason() == DiscontinuationReason.NON_ADHERENCE;

            Type type;
            if (ineffective && intolerant) type = Type.FAILURE_MIXED;
            else if (ineffective) type = Type.FAILURE_INEFFECTIVE;
            else if (intolerant) type = Type.FAILURE_INTOLERANCE;
            else if (next != null && nonAdherence) type = Type.SWITCH_NON_ADHERENCE;
            else if (next != null) type = Type.SWITCH_UNSPECIFIED;
            else continue;

            LocalDate date = next == null ? e.end() : (next.start().isAfter(e.end()) ? next.start() : e.end());
            double confidence = switch (type) {
                case SWITCH_UNSPECIFIED -> 0.5;
                case FAILURE_INTOLERANCE -> inferredIntolerance ? 0.6 : 0.9;
                default -> 0.85;
            };
            String desc = describe(type, e, next);
            TreatmentPattern p = new TreatmentPattern(type, date, e.conceptId(), e.conceptName(),
                    next == null ? null : next.conceptId(), next == null ? null : next.conceptName(), desc, confidence);
            out.add(p);
            if (type.isFailure()) {
                LocalDate evidence = e.responses().stream()
                        .filter(r -> r.response().isInadequate())
                        .map(MedicationEpisode.DatedResponse::date)
                        .max(Comparator.naturalOrder())
                        .orElse(e.end());
                failures.add(new Failure(p, evidence));
            }
        }

        // Treatment-resistance criteria: inadequate response to N distinct non-clozapine antipsychotics.
        LocalDate trsDate = null;
        Set<String> failedForEfficacy = new LinkedHashSet<>();
        for (Failure fail : failures.stream().sorted(Comparator.comparing(Failure::evidenceDate)).toList()) {
            TreatmentPattern f = fail.pattern();
            if (f.type() == Type.FAILURE_INTOLERANCE) continue;
            if (cfg.clozapineConceptIds().contains(f.fromConceptId())) continue;
            failedForEfficacy.add(f.fromConceptId());
            if (failedForEfficacy.size() >= cfg.minTrialsForTrs()) {
                trsDate = fail.evidenceDate();
                out.add(new TreatmentPattern(Type.TRS_CRITERIA_MET, trsDate, null, null, null, null,
                        "Inadequate response documented for " + failedForEfficacy.size()
                                + " antipsychotics: treatment-resistance criteria met", 0.8));
                break;
            }
        }

        MedicationEpisode cloz = ap.stream().filter(e -> cfg.clozapineConceptIds().contains(e.conceptId()))
                .findFirst().orElse(null);
        LocalDate clozStart = null;
        Long delay = null;
        Integer trialsBefore = null;
        if (cloz != null) {
            clozStart = cloz.start();
            final LocalDate cs = clozStart;
            trialsBefore = (int) ap.stream()
                    .filter(e -> !cfg.clozapineConceptIds().contains(e.conceptId()))
                    .filter(e -> e.start().isBefore(cs))
                    .map(MedicationEpisode::conceptId).distinct().count();
            if (trsDate != null && !clozStart.isBefore(trsDate)) delay = ChronoUnit.DAYS.between(trsDate, clozStart);
            out.add(new TreatmentPattern(Type.CLOZAPINE_STARTED, clozStart, null, null, cloz.conceptId(),
                    cloz.conceptName(), "Clozapine started after " + trialsBefore + " prior antipsychotic trial(s)"
                    + (delay != null ? "; " + delay + " days after treatment-resistance criteria were met" : ""),
                    0.9));
        }

        int trials = (int) ap.stream().map(MedicationEpisode::conceptId).distinct().count();
        return new PatientTrajectory.Metrics(trials, ap.get(0).conceptId(), trsDate, clozStart, delay, trialsBefore);
    }

    private static String describe(Type type, MedicationEpisode e, MedicationEpisode next) {
        String target = next == null ? "" : " → " + next.conceptName();
        String effects = e.sideEffects().isEmpty() ? "" : " (" + String.join(", ", e.sideEffects()) + ")";
        return switch (type) {
            case FAILURE_INEFFECTIVE -> e.conceptName() + " stopped after inadequate response" + target;
            case FAILURE_INTOLERANCE -> e.conceptName() + " stopped due to adverse effects" + effects + target;
            case FAILURE_MIXED -> e.conceptName() + " stopped: inadequate response and adverse effects" + effects + target;
            case SWITCH_NON_ADHERENCE -> e.conceptName() + " switched following non-adherence" + target;
            case SWITCH_UNSPECIFIED -> e.conceptName() + " switched (reason not documented)" + target;
            default -> e.conceptName();
        };
    }

    /** Groups observations by patient and builds a trajectory for each. */
    public List<PatientTrajectory> buildAll(List<MedicationObservation> observations,
                                            Map<String, LocalDate> followUpEndByPatient) {
        Map<String, List<MedicationObservation>> byPatient = observations.stream()
                .collect(Collectors.groupingBy(MedicationObservation::patientId, TreeMap::new, Collectors.toList()));
        List<PatientTrajectory> out = new ArrayList<>();
        Set<String> patients = new TreeSet<>(byPatient.keySet());
        if (followUpEndByPatient != null) patients.addAll(followUpEndByPatient.keySet());
        for (String p : patients) {
            out.add(build(p, byPatient.getOrDefault(p, List.of()),
                    followUpEndByPatient == null ? null : followUpEndByPatient.get(p)));
        }
        return out;
    }
}
