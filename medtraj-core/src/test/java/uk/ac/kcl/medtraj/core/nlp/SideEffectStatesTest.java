package uk.ac.kcl.medtraj.core.nlp;

import org.junit.jupiter.api.Test;
import uk.ac.kcl.medtraj.core.model.ClinicalNote;
import uk.ac.kcl.medtraj.core.model.MedicationMention;
import uk.ac.kcl.medtraj.core.model.OntologyConcept;
import uk.ac.kcl.medtraj.core.model.ResponseCategory;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** Response wording that describes a side effect is not the drug's response. */
class SideEffectStatesTest {

    private static final ConceptMatcher SCOPE = new ConceptMatcher(List.of(
            new OntologyConcept("haloperidol", "Haloperidol", "Antipsychotic", null, null, List.of()),
            new OntologyConcept("olanzapine", "Olanzapine", "Antipsychotic", null, null, List.of()),
            new OntologyConcept("risperidone", "Risperidone", "Antipsychotic", null, null, List.of()),
            new OntologyConcept("clozapine", "Clozapine", "Antipsychotic", null, null, List.of())));

    private static ResponseCategory response(String text) {
        List<MedicationMention> raw = new RuleBasedMedicationExtractor()
                .extract(new ClinicalNote("n", "p", LocalDate.of(2024, 3, 1), "Event", text), SCOPE);
        List<MedicationMention> out = SideEffectStates.apply(raw, text, Vocabulary.BUILT_IN);
        assertEquals(1, out.size(), text);
        return out.get(0).response();
    }

    @Test
    void wordingAboutASideEffectIsNotTheDrugsResponse() {
        assertNull(response("Sedation settled but the tremor persists on haloperidol."));
        assertNull(response("On olanzapine; the sedation has settled."));
    }

    @Test
    void aResponseSaidOfTheIllnessOrPatientStays() {
        assertEquals(ResponseCategory.GOOD, response("Mental state settled on olanzapine."));
        assertEquals(ResponseCategory.GOOD, response("Remains on clozapine 400mg, settled."));
        assertEquals(ResponseCategory.GOOD, response("Responded well to risperidone; the sedation has settled."));
    }
}
