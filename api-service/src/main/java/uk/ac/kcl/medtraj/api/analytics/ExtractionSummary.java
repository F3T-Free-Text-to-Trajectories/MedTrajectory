package uk.ac.kcl.medtraj.api.analytics;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * How a project's notes were extracted: notes read and mentions found by each extractor, and what needs attention
 * (notes read by a fallback, notes read with another extraction type than the project's).
 */
public record ExtractionSummary(List<Row> extractors, List<Warning> warnings) {

    /** One extractor, as recorded on notes and mentions ("medspacy+rules-v1", "rules-v1 (llm-fallback)"). */
    public record Row(String extractor, String type, boolean fallback, long notes, long mentions) {
    }

    /** level: "warning" or "info". */
    public record Warning(String level, String code, String message) {
    }

    /** The extraction type an extractor name stands for: RULES, MEDSPACY, LLM or HYBRID. */
    static String typeOf(String extractor) {
        return ExtractorLabel.of(extractor, null).type();
    }

    private static final Map<String, String> TYPE_NAMES = Map.of("RULES", "rules", "MEDSPACY", "medSpaCy", "LLM", "LLM",
            "HYBRID", "hybrid");

    /**
     * The summary for notes and mentions counted by extractor; {@code configuredMode} is the project's extraction type
     * (null for the deployment's default, which the API does not know).
     */
    public static ExtractionSummary of(Map<String, Long> notesByExtractor, Map<String, Long> mentionsByExtractor,
                                       String configuredMode) {
        Map<String, long[]> counts = new LinkedHashMap<>();
        notesByExtractor.forEach((k, v) -> counts.computeIfAbsent(k, x -> new long[2])[0] = v);
        mentionsByExtractor.forEach((k, v) -> counts.computeIfAbsent(k, x -> new long[2])[1] = v);
        List<Row> rows = new ArrayList<>();
        counts.forEach((k, v) -> {
            ExtractorLabel l = ExtractorLabel.of(k, configuredMode);
            rows.add(new Row(k, l.type(), l.fallback(), v[0], v[1]));
        });
        rows.sort((a, b) -> Long.compare(b.notes(), a.notes()));

        long allNotes = rows.stream().mapToLong(Row::notes).sum();
        List<Warning> warnings = new ArrayList<>();
        // one warning per thing that failed: medSpaCy, the LLM, or both
        Map<String, long[]> byFailure = new LinkedHashMap<>();
        for (Row r : rows) {
            if (!r.fallback()) continue;
            long[] c = byFailure.computeIfAbsent(ExtractorLabel.of(r.extractor(), configuredMode).failed(), k -> new long[2]);
            c[0] += r.notes();
            c[1] += r.mentions();
        }
        byFailure.forEach((failed, c) -> {
            if (c[0] == 0) return;
            boolean one = c[0] == 1;
            warnings.add(new Warning("warning", "FALLBACK", String.format(Locale.ROOT,
                    "%,d %s (%s) %s read by a fallback because %s failed or could not be reached (%,d mention%s). "
                    + "Re-extract %s once %s %s working.",
                    c[0], one ? "note" : "notes", pct(c[0], allNotes), one ? "was" : "were", failed, c[1],
                    c[1] == 1 ? "" : "s", one ? "it" : "them", failed, failed.contains(" and ") ? "are" : "is")));
        });
        Map<String, Long> byType = new LinkedHashMap<>();
        rows.stream().filter(r -> !r.fallback()).forEach(r -> byType.merge(r.type(), r.notes(), Long::sum));
        String expected = configuredMode == null || configuredMode.isBlank() ? null : configuredMode.toUpperCase(Locale.ROOT);
        if (expected != null) {
            long other = byType.entrySet().stream().filter(e -> !e.getKey().equals(expected)).mapToLong(Map.Entry::getValue).sum();
            if (other > 0) {
                warnings.add(new Warning("warning", "OTHER_TYPE", String.format(Locale.ROOT,
                        "%,d notes (%s) were extracted with another extraction type than this project's (%s): %s. "
                        + "Re-extract the project so that all its notes are read the same way.",
                        other, pct(other, allNotes), TYPE_NAMES.get(expected), describe(byType, expected))));
            }
        } else if (byType.size() > 1) {
            warnings.add(new Warning("warning", "MIXED_TYPES", "Notes were extracted with more than one extraction type ("
                    + describe(byType, null) + "), e.g. after the extraction type changed. Re-extract the project so that "
                    + "all its notes are read the same way."));
        }
        return new ExtractionSummary(List.copyOf(rows), List.copyOf(warnings));
    }

    private static String describe(Map<String, Long> byType, String except) {
        List<String> parts = new ArrayList<>();
        byType.forEach((t, n) -> {
            if (!t.equals(except)) parts.add(String.format(Locale.ROOT, "%s %,d", TYPE_NAMES.get(t), n));
        });
        return String.join(", ", parts);
    }

    private static String pct(long n, long of) {
        if (of == 0) return "0%";
        double p = 100.0 * n / of;
        return p > 0 && p < 1 ? "<1%" : String.format(Locale.ROOT, "%.0f%%", p);
    }
}
