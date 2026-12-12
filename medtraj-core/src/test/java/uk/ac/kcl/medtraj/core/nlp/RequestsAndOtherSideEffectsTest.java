package uk.ac.kcl.medtraj.core.nlp;

import org.junit.jupiter.api.Test;
import uk.ac.kcl.medtraj.core.TestOntology;
import uk.ac.kcl.medtraj.core.model.Certainty;
import uk.ac.kcl.medtraj.core.model.ClinicalNote;
import uk.ac.kcl.medtraj.core.model.MedicationAction;
import uk.ac.kcl.medtraj.core.model.MedicationMention;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** The decisions of 12 Dec: requests, drugs named in discussion, labelled side effects, typographic apostrophes. */
class RequestsAndOtherSideEffectsTest {

    private final RuleBasedMedicationExtractor extractor = new RuleBasedMedicationExtractor();

    /** As extraction runs: the extractor on plain apostrophes, then the steps after it, then the text as written. */
    private List<MedicationMention> run(String written) {
        String text = NoteText.forAnalysis(written);
        List<MedicationMention> ms = extractor.extract(new ClinicalNote("d1", "p1", LocalDate.of(2021, 3, 1), "Progress note", text),
                TestOntology.matcher());
        ms = RequestedChanges.apply(ms, text);
        ms = PostStopEffects.apply(ms, text);
        return NoteText.restore(ms, text, written);
    }

    private static List<String> effects(MedicationMention m) {
        return m.assertedSideEffects().stream().map(f -> f.name()).toList();
    }

    @Test
    void aRequestToStopLeavesTheDrugCurrentAndARequestToTryIsHypothetical() {
        List<MedicationMention> ms = run("Requesting to stop sertraline and try aripiprazole.");
        assertEquals(Certainty.CURRENT, ms.get(0).certainty());
        assertEquals(MedicationAction.MENTION, ms.get(0).action());
        assertNull(ms.get(0).discontinuationReason());
        assertEquals(Certainty.HYPOTHETICAL, ms.get(1).certainty());
        MedicationMention off = run("She wants to come off her olanzapine because of weight gain.").get(0);
        assertEquals(Certainty.CURRENT, off.certainty());
        assertEquals(MedicationAction.MENTION, off.action());
        // whichever extractor said otherwise (an LLM answering hypothetical stop)
        MedicationMention.Builder b = run("Asked to stop olanzapine.").get(0).toBuilder();
        b.certainty = Certainty.HYPOTHETICAL;
        b.action = MedicationAction.STOP;
        MedicationMention fixed = RequestedChanges.apply(List.of(b.build()), "Asked to stop olanzapine.").get(0);
        assertEquals(Certainty.CURRENT, fixed.certainty());
        assertEquals(MedicationAction.MENTION, fixed.action());
    }

    @Test
    void aDrugNamedInDiscussionIsHypotheticalOnlyThatDrug() {
        assertEquals(Certainty.HYPOTHETICAL, run("Weight gain associated with olanzapine was discussed.").get(0).certainty());
        assertEquals(Certainty.HYPOTHETICAL, run("A side effect also associated with clozapine.").get(0).certainty());
        List<MedicationMention> unlike = run("Unlike olanzapine, aripiprazole has not caused weight gain.");
        assertEquals(Certainty.HYPOTHETICAL, unlike.get(0).certainty());
        assertEquals(Certainty.CURRENT, unlike.get(1).certainty());
    }

    @Test
    void aSideEffectTheNoteLabelsButTheVocabularyLacksIsOther() {
        assertEquals(List.of("Other: blood dyscrasia"), effects(run("Has developed one side effect (blood dyscrasia) on olanzapine.").get(0)));
        assertEquals(List.of("Other: hair thinning"), effects(run("Hair thinning as a side effect of olanzapine, which she continues.").get(0)));
        assertEquals(List.of("Other: hair thinning"), effects(run("Reports hair thinning, a known side effect of olanzapine.").get(0)));
        assertEquals(List.of("Weight gain"), effects(run("Side effects such as weight gain on olanzapine.").get(0)));
        assertEquals(List.of(), effects(run("No side effects (none reported) on olanzapine.").get(0)));
        assertEquals(Optional.empty(), OtherSideEffects.name("these"));
        assertEquals(Optional.of("Other: blood dyscrasia"), OtherSideEffects.name("Blood dyscrasia"));
    }

    @Test
    void typographicApostrophesAreReadAsPlainOnesAndTheTextIsShownAsWritten() {
        // (negation with them is tested in the medSpaCy service: the rules lexicon has no "doesn't" cues)
        String written = "On olanzapine, she\u2019s settled.";
        assertEquals("On olanzapine, she's settled.", NoteText.forAnalysis(written));
        assertEquals(written.length(), NoteText.forAnalysis(written).length());
        MedicationMention m = run(written).get(0);
        assertEquals(written, m.evidence());
        assertEquals("olanzapine", m.matchedText());
    }
}
