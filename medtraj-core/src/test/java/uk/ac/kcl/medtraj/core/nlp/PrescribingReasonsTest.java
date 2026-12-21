package uk.ac.kcl.medtraj.core.nlp;

import org.junit.jupiter.api.Test;
import uk.ac.kcl.medtraj.core.model.ClinicalNote;
import uk.ac.kcl.medtraj.core.model.MedicationMention;
import uk.ac.kcl.medtraj.core.model.OntologyConcept;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** A side effect named as the reason a drug is given is not that drug's side effect. */
class PrescribingReasonsTest {

    private static final ConceptMatcher SCOPE = new ConceptMatcher(List.of(
            concept("metformin", "Metformin"), concept("propranolol", "Propranolol"), concept("procyclidine", "Procyclidine"),
            concept("haloperidol", "Haloperidol"), concept("olanzapine", "Olanzapine"), concept("aripiprazole", "Aripiprazole"),
            concept("clozapine", "Clozapine"), concept("hyoscine", "Hyoscine")));

    private static OntologyConcept concept(String id, String name) {
        return new OntologyConcept(id, name, "Other", null, null, List.of());
    }

    /** Each drug's asserted side effects after extraction and this step. */
    private static Map<String, List<String>> read(String text) {
        List<MedicationMention> ms = PrescribingReasons.apply(new RuleBasedMedicationExtractor()
                .extract(new ClinicalNote("n", "p", LocalDate.of(2024, 3, 1), "Event", text), SCOPE), text);
        Map<String, List<String>> out = new LinkedHashMap<>();
        for (MedicationMention m : ms) {
            out.computeIfAbsent(m.conceptId(), k -> new java.util.ArrayList<>())
                    .addAll(m.assertedSideEffects().stream().map(s -> s.name()).toList());
        }
        return out;
    }

    @Test
    void theReasonADrugIsGivenIsNotItsSideEffect() {
        assertEquals(Map.of("metformin", List.of()), read("Metformin 500mg started for antipsychotic-induced weight gain."));
        assertEquals(Map.of("propranolol", List.of()), read("Propranolol prescribed to treat akathisia."));
        assertEquals(Map.of("aripiprazole", List.of()), read("Switched to aripiprazole for the weight gain."));
    }

    @Test
    void aSideEffectOfTheDrugItselfStays() {
        assertEquals(List.of("Weight gain"), read("Olanzapine stopped because of weight gain.").get("olanzapine"));
        assertEquals(List.of("Sedation"), read("Olanzapine reduced for sedation.").get("olanzapine"));
        assertEquals(List.of("Weight gain"), read("Weight gain on olanzapine.").get("olanzapine"));
        // named with another drug: that drug's, as before
        assertEquals(List.of("Extrapyramidal symptoms"), read("Procyclidine 5mg started for stiffness on haloperidol.").get("haloperidol"));
        assertEquals(List.of("Hypersalivation"), read("Hyoscine started for clozapine-induced hypersalivation.").get("clozapine"));
        // in another clause: not the reason
        assertEquals(List.of("Weight gain"), read("Clozapine continued for psychosis; weight gain noted.").get("clozapine"));
    }
}
