package uk.ac.kcl.medtraj.extraction;

import org.junit.jupiter.api.Test;
import uk.ac.kcl.medtraj.common.pipeline.ExtractionChoice;
import uk.ac.kcl.medtraj.core.model.ClinicalNote;
import uk.ac.kcl.medtraj.core.model.DrugClasses;
import uk.ac.kcl.medtraj.core.model.OntologyConcept;
import uk.ac.kcl.medtraj.core.nlp.ConceptMatcher;
import uk.ac.kcl.medtraj.core.nlp.MedicationExtractor;
import uk.ac.kcl.medtraj.core.nlp.RuleBasedMedicationExtractor;
import uk.ac.kcl.medtraj.extraction.llm.LlmClient;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ExtractorRegistryTest {

    private static final LlmClient MODEL = new LlmClient() {
        public String complete(String s, String u) { return "{\"medications\": []}"; }
        public String modelName() { return "google/medgemma-27b-text-it"; }
    };

    private final ExtractionProperties props = rulesDeployment();
    private final MedicationExtractor rules = new RuleBasedMedicationExtractor();
    private final ExtractorRegistry registry = new ExtractorRegistry(props, MODEL, (t, s) -> List.of(), rules);

    @Test
    void eachProjectGetsItsExtractionTypeWithTheDeploymentsModel() {
        assertThat(registry.forChoice(null)).isSameAs(rules);
        assertThat(registry.forChoice(ExtractionChoice.DEFAULT)).isSameAs(rules);
        assertThat(registry.forChoice(new ExtractionChoice("RULES", null))).isSameAs(rules);     // same as the default
        assertThat(registry.forChoice(new ExtractionChoice("HYBRID", null)).name())
                .isEqualTo("hybrid(rules-v1+llm:google/medgemma-27b-text-it)");
        assertThat(registry.forChoice(new ExtractionChoice("hybrid", "medspacy")).name())
                .isEqualTo("hybrid(medspacy+rules-v1+llm:google/medgemma-27b-text-it)");
        assertThat(registry.forChoice(new ExtractionChoice("LLM", null)).name()).isEqualTo("llm:google/medgemma-27b-text-it");
        assertThat(registry.forChoice(new ExtractionChoice("MEDSPACY", null)).name()).isEqualTo("medspacy+rules-v1");
        assertThat(registry.forChoice(new ExtractionChoice("LLM", null))).isSameAs(registry.forChoice(new ExtractionChoice("LLM", null)));
        // an unknown type falls back to the deployment default rather than failing notes
        assertThat(registry.forChoice(new ExtractionChoice("NONSENSE", null))).isSameAs(rules);

        ConceptMatcher scope = new ConceptMatcher(List.of(new OntologyConcept("olanzapine", "Olanzapine",
                DrugClasses.ANTIPSYCHOTIC, null, null, List.of())));
        ClinicalNote note = new ClinicalNote("d", "p", LocalDate.of(2024, 1, 1), "Event", "Started olanzapine 10mg.");
        assertThat(registry.forChoice(new ExtractionChoice("HYBRID", null)).extract(note, scope))
                .singleElement().satisfies(m -> assertThat(m.extractor()).isEqualTo("hybrid(rules-v1+llm:google/medgemma-27b-text-it)"));
    }

    /** A deployment whose default is the rules (the default extractor passed in below). */
    private static ExtractionProperties rulesDeployment() {
        ExtractionProperties p = new ExtractionProperties();
        p.setMode(ExtractionProperties.Mode.RULES);
        return p;
    }
}
