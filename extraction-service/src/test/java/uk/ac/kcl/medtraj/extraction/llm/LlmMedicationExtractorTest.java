package uk.ac.kcl.medtraj.extraction.llm;

import org.junit.jupiter.api.Test;
import uk.ac.kcl.medtraj.core.model.Certainty;
import uk.ac.kcl.medtraj.core.model.ClinicalNote;
import uk.ac.kcl.medtraj.core.model.DiscontinuationReason;
import uk.ac.kcl.medtraj.core.model.DrugClasses;
import uk.ac.kcl.medtraj.core.model.MedicationAction;
import uk.ac.kcl.medtraj.core.model.MedicationMention;
import uk.ac.kcl.medtraj.core.model.OntologyConcept;
import uk.ac.kcl.medtraj.core.model.ResponseCategory;
import uk.ac.kcl.medtraj.core.nlp.ConceptMatcher;
import uk.ac.kcl.medtraj.core.nlp.RuleBasedMedicationExtractor;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class LlmMedicationExtractorTest {

    private static final ConceptMatcher SCOPE = new ConceptMatcher(List.of(
            new OntologyConcept("olanzapine", "Olanzapine", DrugClasses.ANTIPSYCHOTIC, null, "N05AH03", List.of("Zyprexa")),
            new OntologyConcept("aripiprazole", "Aripiprazole", DrugClasses.ANTIPSYCHOTIC, null, "N05AX12", List.of("Abilify")),
            new OntologyConcept("clozapine", "Clozapine", DrugClasses.ANTIPSYCHOTIC, null, "N05AH02", List.of())));

    private static final String TEXT = "Seen in clinic. Switched from olanzapine to aripiprazole 10mg due to weight gain. "
            + "Clozapine was discussed as a future option.";

    private static final ClinicalNote NOTE = new ClinicalNote("d1", "p1", LocalDate.of(2022, 5, 1), "Letter", TEXT);

    private static final String MODEL_JSON = """
            ```json
            {"medications": [
              {"drug": "olanzapine", "evidence": "Switched from olanzapine to aripiprazole 10mg due to weight gain.",
               "dose": null, "frequency": null, "route": null, "action": "SWITCH_FROM", "certainty": "CURRENT",
               "response": null, "adherence": null, "discontinuation_reason": "ADVERSE_EFFECT",
               "side_effects": [{"name": "weight gain", "negated": false}]},
              {"drug": "Aripiprazole", "evidence": "Switched from olanzapine to aripiprazole 10mg due to weight gain.",
               "dose": "10mg", "action": "switch_to", "certainty": "CURRENT", "side_effects": []},
              {"drug": "clozapine", "evidence": "clozapine was discussed as a  future option.",
               "action": "MENTION", "certainty": "HYPOTHETICAL", "side_effects": []},
              {"drug": "paracetamol", "evidence": "not in the note", "action": "START"}
            ]}
            ```""";

    @Test
    void groundsModelOutputInTheSourceText() {
        LlmMedicationExtractor extractor = new LlmMedicationExtractor((s, u) -> MODEL_JSON, new RuleBasedMedicationExtractor());
        List<MedicationMention> ms = extractor.extract(NOTE, SCOPE);

        assertThat(ms).hasSize(3); // paracetamol is out of scope and dropped
        MedicationMention olz = ms.get(0);
        assertThat(olz.conceptId()).isEqualTo("olanzapine");
        assertThat(TEXT.substring(olz.start(), olz.end())).isEqualTo("olanzapine");
        assertThat(olz.action()).isEqualTo(MedicationAction.SWITCH_FROM);
        assertThat(olz.discontinuationReason()).isEqualTo(DiscontinuationReason.ADVERSE_EFFECT);
        assertThat(olz.sideEffects()).singleElement().satisfies(se -> {
            assertThat(se.name()).isEqualTo("Weight gain");
            assertThat(TEXT.substring(se.start(), se.end())).isEqualToIgnoringCase("weight gain");
        });

        MedicationMention ari = ms.get(1);
        assertThat(ari.action()).isEqualTo(MedicationAction.SWITCH_TO);
        assertThat(ari.doseValue()).isEqualTo(10.0);

        MedicationMention cloz = ms.get(2);
        assertThat(cloz.certainty()).isEqualTo(Certainty.HYPOTHETICAL);
        assertThat(TEXT.substring(cloz.evidenceStart(), cloz.evidenceEnd())).startsWith("Clozapine was discussed");
        assertThat(ms).allMatch(m -> m.extractor().startsWith("llm:"));
    }

    @Test
    void fallsBackToRulesWhenModelFails() {
        LlmMedicationExtractor extractor = new LlmMedicationExtractor((s, u) -> {
            throw new IllegalStateException("model offline");
        }, new RuleBasedMedicationExtractor());
        List<MedicationMention> ms = extractor.extract(NOTE, SCOPE);
        assertThat(ms).isNotEmpty();
        assertThat(ms).allMatch(m -> m.extractor().endsWith("(llm-fallback)"));
    }

    @Test
    void doesNotCallModelWhenNoInScopeMedicationIsPresent() {
        LlmMedicationExtractor extractor = new LlmMedicationExtractor((s, u) -> {
            throw new AssertionError("should not be called");
        }, new RuleBasedMedicationExtractor());
        ClinicalNote note = new ClinicalNote("d2", "p1", LocalDate.now(), "Letter", "Sertraline 50mg continued.");
        assertThat(extractor.extract(note, SCOPE)).isEmpty();
    }

    @Test
    void hybridPrefersModelContextButKeepsRuleSpans() {
        String json = """
                {"medications": [{"drug": "aripiprazole",
                  "evidence": "Switched from olanzapine to aripiprazole 10mg due to weight gain.",
                  "action": "SWITCH_TO", "certainty": "CURRENT", "response": "GOOD", "side_effects": []}]}""";
        HybridMedicationExtractor hybrid = new HybridMedicationExtractor(new RuleBasedMedicationExtractor(),
                new LlmMedicationExtractor((s, u) -> json, new RuleBasedMedicationExtractor()));
        List<MedicationMention> ms = hybrid.extract(NOTE, SCOPE);
        MedicationMention ari = ms.stream().filter(m -> m.conceptId().equals("aripiprazole")).findFirst().orElseThrow();
        assertThat(ari.response()).isEqualTo(ResponseCategory.GOOD);
        assertThat(ari.dose()).isEqualTo("10mg");
        assertThat(ms).anyMatch(m -> m.conceptId().equals("olanzapine"));
        assertThat(ms).allMatch(m -> m.extractor().startsWith("hybrid("));
    }

    @Test
    void chunksLongNotesOnSentenceBoundaries() {
        LlmMedicationExtractor extractor = new LlmMedicationExtractor((s, u) -> "{}", new RuleBasedMedicationExtractor(), 50);
        String text = "First sentence is here. Second sentence follows on. Third sentence ends it.";
        var chunks = extractor.chunks(text);
        assertThat(chunks).hasSizeGreaterThan(1);
        assertThat(chunks).allMatch(c -> c.end() - c.start() <= 50 || text.substring(c.start(), c.end()).indexOf(". ") < 0);
    }
}
