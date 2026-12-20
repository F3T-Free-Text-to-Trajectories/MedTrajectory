package uk.ac.kcl.medtraj.core.nlp;

import org.junit.jupiter.api.Test;
import uk.ac.kcl.medtraj.core.model.ClinicalNote;
import uk.ac.kcl.medtraj.core.model.MedicationMention;
import uk.ac.kcl.medtraj.core.showcase.ShowcasePatientTest;

import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The vocabulary the extractors match can come from outside the code (docs/EDITABLE-CONCEPTS.md). */
class VocabularyTest {

    private static final RuleBasedMedicationExtractor RULES = new RuleBasedMedicationExtractor();

    /** The built-in terms, rebuilt as a deployment's vocabulary is (from Postgres rows), give identical results. */
    @Test
    void aVocabularyRebuiltFromTheBuiltInTermsReadsTheSampleNotesIdentically() throws Exception {
        Vocabulary rebuilt = Vocabulary.of("1", Vocabulary.builtInSideEffects(), Vocabulary.builtInResponses());
        ConceptMatcher scope = new ConceptMatcher(ShowcasePatientTest.ontology());
        List<List<String>> rows = ShowcasePatientTest.csv(Path.of("..", "sample-data", "notes.csv"));
        int mentions = 0;
        for (List<String> r : rows) {
            ClinicalNote note = new ClinicalNote(r.get(0), r.get(1), LocalDate.parse(r.get(2)), r.get(3), r.get(4));
            List<MedicationMention> builtIn = RULES.extract(note, scope, Vocabulary.BUILT_IN);
            assertEquals(builtIn, RULES.extract(note, scope, rebuilt), note.docId());
            mentions += builtIn.size();
        }
        assertTrue(rows.size() > 2000 && mentions > 1000, rows.size() + " notes, " + mentions + " mentions");
    }

    @Test
    void anAddedSideEffectIsFoundAndAnUnknownOneStaysOther() {
        ConceptMatcher scope = new ConceptMatcher(List.of(new uk.ac.kcl.medtraj.core.model.OntologyConcept(
                "clozapine", "Clozapine", "Antipsychotic", null, null, List.of())));
        ClinicalNote note = new ClinicalNote("n", "p", LocalDate.of(2024, 1, 1), "Event",
                "Clozapine continued; side effects: persistent hiccups.");
        assertEquals(List.of("Other: persistent hiccups"), sideEffects(RULES.extract(note, scope, Vocabulary.BUILT_IN)));

        List<Vocabulary.Term> se = new ArrayList<>(Vocabulary.builtInSideEffects());
        se.add(new Vocabulary.Term("Hiccups", Vocabulary.phraseRegex("hiccup")));
        Vocabulary added = Vocabulary.of("2", se, Vocabulary.builtInResponses());
        assertEquals(List.of("Hiccups"), sideEffects(RULES.extract(note, scope, added)));
    }

    @Test
    void plainPhrasesMatchLiterallyWithFlexibleSpacingAndPlurals() {
        Lexicon<String> lex = new Lexicon<String>().add("X", Vocabulary.phraseRegex("Dry  mouth"));
        assertTrue(lex.matchesAny("Complains of dry-mouth at night"));
        assertTrue(lex.matchesAny("dry mouths"));
        assertFalse(lex.matchesAny("dry mouthwash"));
        Lexicon<String> dots = new Lexicon<String>().add("Y", Vocabulary.phraseRegex("q.t. prolonged"));
        assertTrue(dots.matchesAny("q.t. prolonged on ECG"));
        assertFalse(dots.matchesAny("qxtx prolonged"));                  // a dot is a dot, not "any character"
    }

    private static List<String> sideEffects(List<MedicationMention> ms) {
        return ms.stream().flatMap(m -> m.sideEffects().stream()).map(s -> s.name()).toList();
    }
}
