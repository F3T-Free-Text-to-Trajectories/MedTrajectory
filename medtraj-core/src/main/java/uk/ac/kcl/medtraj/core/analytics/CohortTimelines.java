package uk.ac.kcl.medtraj.core.analytics;

import uk.ac.kcl.medtraj.core.analytics.CohortSummary.Count;
import uk.ac.kcl.medtraj.core.model.DrugClasses;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Cohort-level longitudinal views derived from patient trajectories:
 * <ul>
 *   <li><b>calendar</b>: patients exposed to each medication, month by month, with the number in follow-up</li>
 *   <li><b>aligned</b>: proportion on each antipsychotic at each month after the first antipsychotic</li>
 *   <li><b>sequences</b>: lines of antipsychotic treatment (1st, 2nd, 3rd ...) as nodes and flows</li>
 * </ul>
 * All patient counts are small-number suppressed with the project threshold.
 */
public final class CohortTimelines {

    public record Series(String conceptId, String name, String drugClass, List<Count> patients, List<Double> percent) {
    }

    public record Calendar(List<String> months, List<Count> followUp, List<Series> series) {
    }

    public record Aligned(List<Integer> months, List<Count> atRisk, List<Series> series) {
    }

    public record Node(String id, int level, String conceptId, String name, Count patients) {
    }

    public record Link(String source, String target, Count patients) {
    }

    /**
     * @param hiddenLinks flows between treatments involving fewer patients than the suppression threshold
     */
    public record Sequences(int levels, Count patients, List<Node> nodes, List<Link> links, int hiddenLinks) {
    }

    public record Result(int suppressionThreshold, Calendar calendar, Aligned aligned, Sequences sequences) {
    }

    public static final String OTHER = "other";

    private final int k;
    private final int maxSeries;
    private final int alignedMonths;
    private final int levels;

    /**
     * @param maxSeries     medications shown as separate lines (the rest are omitted from line charts)
     * @param alignedMonths months after the first antipsychotic covered by the aligned view
     * @param levels        lines of treatment in the sequence view
     */
    public CohortTimelines(AnalyticsConfig cfg, int maxSeries, int alignedMonths, int levels) {
        this.k = cfg.suppressionThreshold();
        this.maxSeries = maxSeries;
        this.alignedMonths = alignedMonths;
        this.levels = levels;
    }

    private Count count(long n) {
        return Count.of(n, k);
    }

    private Double percent(long n, long denominator) {
        if (denominator == 0) return null;
        if (k > 0 && ((n > 0 && n < k) || denominator < k)) return null;
        return Math.round(1000.0 * n / denominator) / 10.0;
    }

    public Result compute(List<PatientTrajectory> trajectories) {
        return new Result(k, calendar(trajectories), aligned(trajectories), sequences(trajectories));
    }

    // ------------------------------------------------------------------ calendar time

    public Calendar calendar(List<PatientTrajectory> ts) {
        LocalDate first = ts.stream().map(PatientTrajectory::firstDate).filter(d -> d != null)
                .min(Comparator.naturalOrder()).orElse(null);
        // End at the last in-scope exposure (follow-up can run on through out-of-scope records), and never
        // plot months that have not happened yet: future dates in source data are data-entry errors.
        LocalDate last = ts.stream().flatMap(t -> t.episodes().stream()).map(MedicationEpisode::end)
                .filter(d -> d != null).max(Comparator.naturalOrder()).orElse(null);
        if (last != null && last.isAfter(LocalDate.now())) last = LocalDate.now();
        if (first == null || last == null || last.isBefore(first)) return new Calendar(List.of(), List.of(), List.of());

        List<YearMonth> months = new ArrayList<>();
        for (YearMonth m = YearMonth.from(first); !m.isAfter(YearMonth.from(last)); m = m.plusMonths(1)) months.add(m);

        List<String[]> top = topConcepts(ts, e -> true);
        long[] followUp = new long[months.size()];
        Map<String, long[]> exposed = new LinkedHashMap<>();
        top.forEach(c -> exposed.put(c[0], new long[months.size()]));

        for (PatientTrajectory t : ts) {
            for (int i = 0; i < months.size(); i++) {
                LocalDate ms = months.get(i).atDay(1);
                LocalDate me = months.get(i).atEndOfMonth();
                if (t.firstDate() != null && t.lastDate() != null && !t.firstDate().isAfter(me) && !t.lastDate().isBefore(ms)) {
                    followUp[i]++;
                }
                for (Map.Entry<String, long[]> en : exposed.entrySet()) {
                    String id = en.getKey();
                    boolean on = t.episodes().stream().anyMatch(e -> e.conceptId().equals(id) && e.overlaps(ms, me));
                    if (on) en.getValue()[i]++;
                }
            }
        }
        List<Count> fu = new ArrayList<>();
        for (long n : followUp) fu.add(count(n));
        List<Series> series = new ArrayList<>();
        for (String[] c : top) series.add(series(c, exposed.get(c[0]), followUp));
        return new Calendar(months.stream().map(YearMonth::toString).toList(), fu, series);
    }

    // ------------------------------------------------------------------ aligned to first antipsychotic

    public Aligned aligned(List<PatientTrajectory> ts) {
        List<Integer> months = new ArrayList<>();
        for (int m = 0; m <= alignedMonths; m++) months.add(m);
        List<String[]> top = topConcepts(ts, e -> isAntipsychotic(e.drugClass()));
        long[] atRisk = new long[months.size()];
        Map<String, long[]> on = new LinkedHashMap<>();
        top.forEach(c -> on.put(c[0], new long[months.size()]));

        for (PatientTrajectory t : ts) {
            LocalDate anchor = t.episodes().stream().filter(e -> isAntipsychotic(e.drugClass()))
                    .map(MedicationEpisode::start).min(Comparator.naturalOrder()).orElse(null);
            if (anchor == null || t.lastDate() == null) continue;
            for (int i = 0; i < months.size(); i++) {
                LocalDate d = anchor.plusMonths(months.get(i));
                if (d.isAfter(t.lastDate())) break; // no longer in follow-up
                atRisk[i]++;
                for (Map.Entry<String, long[]> en : on.entrySet()) {
                    String id = en.getKey();
                    if (t.episodes().stream().anyMatch(e -> e.conceptId().equals(id) && e.overlaps(d, d))) en.getValue()[i]++;
                }
            }
        }
        List<Count> risk = new ArrayList<>();
        for (long n : atRisk) risk.add(count(n));
        List<Series> series = new ArrayList<>();
        for (String[] c : top) series.add(series(c, on.get(c[0]), atRisk));
        return new Aligned(months, risk, series);
    }

    // ------------------------------------------------------------------ treatment sequences

    public Sequences sequences(List<PatientTrajectory> ts) {
        Map<String, String> names = new HashMap<>();
        List<List<String>> paths = new ArrayList<>();
        for (PatientTrajectory t : ts) {
            List<String> path = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            t.episodes().stream().filter(e -> isAntipsychotic(e.drugClass()))
                    .sorted(Comparator.comparing(MedicationEpisode::start).thenComparing(MedicationEpisode::conceptName))
                    .forEach(e -> {
                        names.put(e.conceptId(), e.conceptName());
                        if (seen.add(e.conceptId()) && path.size() < levels) path.add(e.conceptId());
                    });
            if (!path.isEmpty()) paths.add(path);
        }

        // Node counts per level, folding medications below the threshold into "Other".
        List<Map<String, Integer>> raw = new ArrayList<>();
        for (int l = 0; l < levels; l++) raw.add(new HashMap<>());
        for (List<String> p : paths) for (int l = 0; l < p.size(); l++) raw.get(l).merge(p.get(l), 1, Integer::sum);
        List<Set<String>> kept = new ArrayList<>();
        for (Map<String, Integer> level : raw) {
            Set<String> s = new HashSet<>();
            level.forEach((id, n) -> { if (k <= 0 || n >= k) s.add(id); });
            kept.add(s);
        }
        java.util.function.BiFunction<Integer, String, String> nodeId = (l, id) ->
                (l + 1) + ":" + (kept.get(l).contains(id) ? id : OTHER);

        Map<String, Integer> nodeCounts = new LinkedHashMap<>();
        Map<String, Integer> linkCounts = new LinkedHashMap<>();
        for (List<String> p : paths) {
            for (int l = 0; l < p.size(); l++) {
                String n = nodeId.apply(l, p.get(l));
                nodeCounts.merge(n, 1, Integer::sum);
                if (l + 1 < p.size()) linkCounts.merge(n + ">" + nodeId.apply(l + 1, p.get(l + 1)), 1, Integer::sum);
            }
        }
        List<Node> nodes = new ArrayList<>();
        nodeCounts.entrySet().stream()
                .sorted(Comparator.<Map.Entry<String, Integer>>comparingInt(e -> level(e.getKey()))
                        .thenComparing(e -> e.getKey().endsWith(":" + OTHER))
                        .thenComparing(e -> -e.getValue()))
                .forEach(e -> {
                    String conceptId = e.getKey().substring(e.getKey().indexOf(':') + 1);
                    String name = OTHER.equals(conceptId) ? "Other" : names.getOrDefault(conceptId, conceptId);
                    nodes.add(new Node(e.getKey(), level(e.getKey()), conceptId, name, count(e.getValue())));
                });
        List<Link> links = new ArrayList<>();
        int hidden = 0;
        for (Map.Entry<String, Integer> e : linkCounts.entrySet()) {
            if (k > 0 && e.getValue() < k) {
                hidden++;
                continue;
            }
            String[] st = e.getKey().split(">", 2);
            links.add(new Link(st[0], st[1], count(e.getValue())));
        }
        links.sort(Comparator.comparing((Link l) -> level(l.source())).thenComparing(l -> -l.patients().value()));
        return new Sequences(levels, count(paths.size()), nodes, links, hidden);
    }

    private static int level(String nodeId) {
        return Integer.parseInt(nodeId.substring(0, nodeId.indexOf(':')));
    }

    // ------------------------------------------------------------------ helpers

    /** Medications ranked by the number of patients ever exposed: [conceptId, name, drugClass]. */
    private List<String[]> topConcepts(List<PatientTrajectory> ts, Predicate<MedicationEpisode> filter) {
        Map<String, Set<String>> patients = new HashMap<>();
        Map<String, String[]> info = new HashMap<>();
        for (PatientTrajectory t : ts) {
            for (MedicationEpisode e : t.episodes()) {
                if (!filter.test(e)) continue;
                patients.computeIfAbsent(e.conceptId(), x -> new HashSet<>()).add(t.patientId());
                info.putIfAbsent(e.conceptId(), new String[]{e.conceptId(), e.conceptName(), e.drugClass()});
            }
        }
        return patients.entrySet().stream()
                .sorted(Comparator.comparingInt((Map.Entry<String, Set<String>> e) -> -e.getValue().size())
                        .thenComparing(Map.Entry::getKey))
                .limit(maxSeries)
                .map(e -> info.get(e.getKey()))
                .toList();
    }

    private Series series(String[] concept, long[] numerators, long[] denominators) {
        List<Count> counts = new ArrayList<>();
        List<Double> pct = new ArrayList<>();
        for (int i = 0; i < numerators.length; i++) {
            counts.add(count(numerators[i]));
            pct.add(percent(numerators[i], denominators[i]));
        }
        return new Series(concept[0], concept[1], concept[2], counts, pct);
    }

    private static boolean isAntipsychotic(String drugClass) {
        return DrugClasses.ANTIPSYCHOTIC.equalsIgnoreCase(drugClass);
    }
}
