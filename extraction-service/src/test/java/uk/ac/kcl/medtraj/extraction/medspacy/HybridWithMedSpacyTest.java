package uk.ac.kcl.medtraj.extraction.medspacy;

import org.junit.jupiter.api.Test;
import uk.ac.kcl.medtraj.core.model.Certainty;
import uk.ac.kcl.medtraj.core.model.ClinicalNote;
import uk.ac.kcl.medtraj.core.model.DrugClasses;
import uk.ac.kcl.medtraj.core.model.MedicationMention;
import uk.ac.kcl.medtraj.core.model.OntologyConcept;
import uk.ac.kcl.medtraj.core.model.ResponseCategory;
import uk.ac.kcl.medtraj.core.nlp.ConceptMatcher;
import uk.ac.kcl.medtraj.core.nlp.RuleBasedMedicationExtractor;
import uk.ac.kcl.medtraj.extraction.llm.HybridMedicationExtractor;
import uk.ac.kcl.medtraj.extraction.llm.LlmClient;
import uk.ac.kcl.medtraj.extraction.llm.LlmMedicationExtractor;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** HYBRID with EXTRACTION_HYBRID_BASE=MEDSPACY: rules + medSpaCy + LLM. */
class HybridWithMedSpacyTest {

    private static final ConceptMatcher SCOPE = new ConceptMatcher(List.of(
            new OntologyConcept("aripiprazole", "Aripiprazole", DrugClasses.ANTIPSYCHOTIC, null, null, List.of()),
            new OntologyConcept("olanzapine", "Olanzapine", DrugClasses.ANTIPSYCHOTIC, null, null, List.of()),
            new OntologyConcept("clozapine", "Clozapine", DrugClasses.ANTIPSYCHOTIC, null, null, List.of())));
    private static final String TEXT = "Aripiprazole 10mg daily, good response. Previously tried olanzapine. "
            + "Clozapine was mentioned by the team.";
    private static final ClinicalNote NOTE = new ClinicalNote("d1", "p1", LocalDate.of(2023, 1, 9), "Event", TEXT);

    private static MedSpacyHit hit(String id, String surface, boolean hist) {
        int s = TEXT.indexOf(surface);
        int ss = TEXT.lastIndexOf(". ", s) < 0 ? 0 : TEXT.lastIndexOf(". ", s) + 2;
        return new MedSpacyHit(id, s, s + surface.length(), surface, ss, TEXT.indexOf('.', s) + 1, null,
                false, false, hist, false, false);
    }

    private static final MedSpacyClient MEDSPACY = (t, s) -> List.of(
            hit("aripiprazole", "Aripiprazole", false), hit("olanzapine", "olanzapine", true), hit("clozapine", "Clozapine", false));

    // The model reads the clozapine sentence as hypothetical, and says nothing different about the others
    private static final LlmClient LLM = (sys, user) -> """
            {"medications": [
              {"drug": "aripiprazole", "evidence": "Aripiprazole 10mg daily, good response.", "action": "CONTINUE",
               "certainty": "CURRENT", "response": "GOOD", "side_effects": []},
              {"drug": "olanzapine", "evidence": "Previously tried olanzapine.", "certainty": "CURRENT", "side_effects": []},
              {"drug": "clozapine", "evidence": "Clozapine was mentioned by the team.", "certainty": "HYPOTHETICAL", "side_effects": []}
            ]}""";

    private static HybridMedicationExtractor hybrid(MedSpacyClient ms, LlmClient llm) {
        RuleBasedMedicationExtractor rules = new RuleBasedMedicationExtractor();
        return new HybridMedicationExtractor(new MedSpacyMedicationExtractor(rules, ms), new LlmMedicationExtractor(llm, rules, 6000));
    }

    private static MedicationMention get(List<MedicationMention> ms, String id) {
        return ms.stream().filter(m -> m.conceptId().equals(id)).findFirst().orElseThrow();
    }

    @Test
    void combinesAllThree() {
        HybridMedicationExtractor x = hybrid(MEDSPACY, LLM);
        List<MedicationMention> ms = x.extract(NOTE, SCOPE);
        assertThat(ms).hasSize(3);
        MedicationMention ari = get(ms, "aripiprazole");
        assertThat(ari.doseValue()).isEqualTo(10.0);                              // rules
        assertThat(ari.response()).isEqualTo(ResponseCategory.GOOD);              // LLM
        assertThat(get(ms, "olanzapine").certainty()).isEqualTo(Certainty.HISTORICAL);   // medSpaCy, LLM said current
        assertThat(get(ms, "clozapine").certainty()).isEqualTo(Certainty.HYPOTHETICAL);  // LLM over medSpaCy's current
        assertThat(x.name()).startsWith("hybrid(medspacy+rules-v1+llm");
        assertThat(ms).allSatisfy(m -> assertThat(m.extractor()).isEqualTo(x.name()));
    }

    @Test
    void llmDownKeepsTheMedSpacyReading() {
        List<MedicationMention> ms = hybrid(MEDSPACY, (s, u) -> { throw new IllegalStateException("timeout"); }).extract(NOTE, SCOPE);
        assertThat(get(ms, "olanzapine").certainty()).isEqualTo(Certainty.HISTORICAL);
        assertThat(ms).allSatisfy(m -> assertThat(m.extractor()).isEqualTo("medspacy+rules-v1 (llm-fallback)"));
    }

    @Test
    void medSpacyDownIsStillVisibleInTheLabel() {
        HybridMedicationExtractor x = hybrid((t, s) -> { throw new IllegalStateException("down"); }, LLM);
        List<MedicationMention> ms = x.extract(NOTE, SCOPE);
        assertThat(get(ms, "clozapine").certainty()).isEqualTo(Certainty.HYPOTHETICAL);
        assertThat(ms).allSatisfy(m -> assertThat(m.extractor()).isEqualTo(x.name() + " (medspacy-fallback)"));
    }

    @Test
    void bothDownFallsBackToRulesAndSaysSo() {
        List<MedicationMention> ms = hybrid((t, s) -> { throw new IllegalStateException("down"); },
                (s, u) -> { throw new IllegalStateException("timeout"); }).extract(NOTE, SCOPE);
        assertThat(ms).isNotEmpty().allSatisfy(m ->
                assertThat(m.extractor()).isEqualTo("medspacy+rules-v1 (medspacy-fallback) (llm-fallback)"));
    }
}
