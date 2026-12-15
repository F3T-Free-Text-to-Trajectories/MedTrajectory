package uk.ac.kcl.medtraj.api.analytics;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ExtractionSummaryTest {

    private static Map<String, Long> m(Object... kv) {
        Map<String, Long> out = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) out.put((String) kv[i], ((Number) kv[i + 1]).longValue());
        return out;
    }

    @Test
    void countsByExtractorWithTheirTypesAndFallbacks() {
        ExtractionSummary s = ExtractionSummary.of(
                m("medspacy+rules-v1", 980, "rules-v1 (medspacy-fallback)", 20),
                m("medspacy+rules-v1", 4100, "rules-v1 (medspacy-fallback)", 75), "MEDSPACY");
        assertThat(s.extractors()).extracting(ExtractionSummary.Row::extractor, ExtractionSummary.Row::type,
                        ExtractionSummary.Row::fallback, ExtractionSummary.Row::notes, ExtractionSummary.Row::mentions)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("medspacy+rules-v1", "MEDSPACY", false, 980L, 4100L),
                        org.assertj.core.groups.Tuple.tuple("rules-v1 (medspacy-fallback)", "MEDSPACY", true, 20L, 75L));
        assertThat(s.warnings()).extracting(ExtractionSummary.Warning::message).containsExactly("20 notes (2%) were read "
                + "by a fallback because medSpaCy failed or could not be reached (75 mentions). Re-extract them once medSpaCy is working.");
    }

    @Test
    void hybridFallbacksAreHybridAndGroupedByWhatFailed() {
        ExtractionSummary s = ExtractionSummary.of(
                m("hybrid(medspacy+rules-v1+llm:medgemma)", 900, "medspacy+rules-v1 (llm-fallback)", 30,
                        "hybrid(medspacy+rules-v1+llm:medgemma) (medspacy-fallback)", 1),
                m("hybrid(medspacy+rules-v1+llm:medgemma)", 3000, "medspacy+rules-v1 (llm-fallback)", 90,
                        "hybrid(medspacy+rules-v1+llm:medgemma) (medspacy-fallback)", 1), "HYBRID");
        assertThat(s.extractors()).allMatch(r -> r.type().equals("HYBRID"));
        assertThat(s.warnings()).extracting(ExtractionSummary.Warning::message).containsExactly(
                "30 notes (3%) were read by a fallback because the LLM failed or could not be reached (90 mentions). "
                        + "Re-extract them once the LLM is working.",
                "1 note (<1%) was read by a fallback because medSpaCy failed or could not be reached (1 mention). "
                        + "Re-extract it once medSpaCy is working.");
    }

    @Test
    void labelsGiveTypeAndWhatFailed() {
        assertThat(ExtractorLabel.of("rules-v1", null)).isEqualTo(new ExtractorLabel("RULES", false, null));
        assertThat(ExtractorLabel.of("rules-v1 (llm-fallback)", "LLM")).isEqualTo(new ExtractorLabel("LLM", true, "the LLM"));
        assertThat(ExtractorLabel.of("rules-v1 (llm-fallback)", "HYBRID").type()).isEqualTo("HYBRID");
        assertThat(ExtractorLabel.of("medspacy+rules-v1 (medspacy-fallback) (llm-fallback)", null))
                .isEqualTo(new ExtractorLabel("HYBRID", true, "medSpaCy and the LLM"));
    }


    @Test
    void notesReadWithAnotherTypeThanTheProjectsAreReported() {
        ExtractionSummary s = ExtractionSummary.of(m("rules-v1", 300, "llm:llama3.1:8b", 700), m("rules-v1", 900, "llm:llama3.1:8b", 2000), "LLM");
        assertThat(s.warnings()).extracting(ExtractionSummary.Warning::code).containsExactly("OTHER_TYPE");
        assertThat(s.warnings().get(0).message()).contains("300 notes (30%)").contains("rules 300");
        // with the deployment's default type, only a mixture can be seen
        ExtractionSummary d = ExtractionSummary.of(m("rules-v1", 300, "medspacy+rules-v1", 700), m(), null);
        assertThat(d.warnings()).extracting(ExtractionSummary.Warning::code).containsExactly("MIXED_TYPES");
    }

    @Test
    void aProjectReadOneWayHasNoWarnings() {
        assertThat(ExtractionSummary.of(m("rules-v1", 500), m("rules-v1", 1200), null).warnings()).isEmpty();
        assertThat(ExtractionSummary.of(m(), m(), "RULES").warnings()).isEmpty();
    }
}
