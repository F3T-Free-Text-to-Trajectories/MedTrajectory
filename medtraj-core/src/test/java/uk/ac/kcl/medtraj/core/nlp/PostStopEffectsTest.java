package uk.ac.kcl.medtraj.core.nlp;

import org.junit.jupiter.api.Test;
import uk.ac.kcl.medtraj.core.TestOntology;
import uk.ac.kcl.medtraj.core.model.AfterStopFinding;
import uk.ac.kcl.medtraj.core.model.Certainty;
import uk.ac.kcl.medtraj.core.model.ClinicalNote;
import uk.ac.kcl.medtraj.core.model.MedicationMention;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class PostStopEffectsTest {

    private final RuleBasedMedicationExtractor extractor = new RuleBasedMedicationExtractor();

    private MedicationMention only(String text) {
        List<MedicationMention> ms = PostStopEffects.apply(extractor.extract(
                new ClinicalNote("d1", "p1", LocalDate.of(2021, 3, 1), "Progress note", text), TestOntology.matcher()), text);
        assertEquals(1, ms.size(), text);
        return ms.get(0);
    }

    private static List<String> effects(MedicationMention m) {
        return m.assertedSideEffects().stream().map(f -> f.name()).toList();
    }

    private static List<String> after(MedicationMention m) {
        return m.afterStop().stream().map(AfterStopFinding::label).toList();
    }

    @Test
    void anEffectThatBeganAfterTheStopIsRecordedAsANewEffectNotASideEffect() {
        for (String text : List.of("Back pain exacerbated by weight gain since stopping olanzapine injections.",
                "Since coming off olanzapine he has gained weight.")) {
            MedicationMention m = only(text);
            assertEquals(List.of(), effects(m), text);
            assertEquals(List.of("NEW_EFFECT: Weight gain"), after(m), text);
        }
        assertEquals(Certainty.HISTORICAL, only("Weight gain since stopping olanzapine.").certainty());
    }

    @Test
    void aSideEffectThatResolvedIsRecordedAndLeftAsFound() {
        MedicationMention m = only("The tremor resolved after stopping olanzapine.");
        assertEquals(List.of("SIDE_EFFECT_RESOLVED: Tremor"), after(m));
        assertEquals(1, m.sideEffects().size());
        MedicationMention settled = only("Since stopping olanzapine the sedation has settled.");
        assertEquals(List.of("SIDE_EFFECT_RESOLVED: Sedation"), after(settled));
        assertNull(settled.response());                     // the effect eased: not a response, nor an improvement
    }

    @Test
    void aSideEffectThatContinuedIsANegativeDechallengeKeptAsPresent() {
        for (String text : List.of("Since stopping olanzapine the sedation has continued.",
                "Still sedated since stopping olanzapine.",
                "Sedation persists despite stopping olanzapine.",
                "Since stopping olanzapine the sedation has not resolved.",
                "Since stopping olanzapine the sedation hasn't settled.")) {
            MedicationMention m = only(text);
            assertEquals(List.of("SIDE_EFFECT_PERSISTED: Sedation"), after(m), text);
            assertEquals(List.of("Sedation"), effects(m), text);
            assertEquals(uk.ac.kcl.medtraj.core.model.Certainty.HISTORICAL, m.certainty(), text);   // an earlier stop
            assertNotEquals(uk.ac.kcl.medtraj.core.model.DiscontinuationReason.ADVERSE_EFFECT, m.discontinuationReason(), text);
        }
    }

    @Test
    void eachSideEffectIsReadInItsOwnClause() {
        MedicationMention m = only("Since stopping haloperidol the sedation persists but the tremor resolved.");
        assertEquals(List.of("SIDE_EFFECT_PERSISTED: Sedation", "SIDE_EFFECT_RESOLVED: Tremor"), after(m));
        // a resolving side effect is a positive dechallenge however it is worded, and gives no stop reason either
        MedicationMention eased = only("Since stopping olanzapine the sedation has eased.");
        assertEquals(List.of("SIDE_EFFECT_RESOLVED: Sedation"), after(eased));
        assertNotEquals(uk.ac.kcl.medtraj.core.model.DiscontinuationReason.ADVERSE_EFFECT, eased.discontinuationReason());
    }

    @Test
    void relapseAndImprovementAreRecordedAndNotTakenAsTheDrugsResponse() {
        MedicationMention relapse = only("He relapsed after stopping olanzapine and needed a brief admission.");
        assertEquals(List.of("RELAPSE"), after(relapse));
        assertNull(relapse.response());
        assertEquals(Certainty.HISTORICAL, relapse.certainty());   // stopped earlier: no stop on the note's date
        MedicationMention better = only("Much brighter in mood since stopping sertraline.");
        assertEquals(List.of("IMPROVEMENT"), after(better));
        assertNull(better.response());
    }

    @Test
    void withdrawalSymptomsAreRecordedAsSuch() {
        MedicationMention m = only("Dizzy and nauseous since stopping sertraline, likely discontinuation symptoms; "
                + "these have now passed.");
        assertEquals(List.of(), effects(m));
        assertEquals(List.of("DISCONTINUATION_SYMPTOMS: Dizziness / hypotension", "DISCONTINUATION_SYMPTOMS: Nausea / GI upset"),
                after(m));
    }

    @Test
    void aDrugTakenNowIsLeftAlone() {
        MedicationMention m = only("Weight gain on olanzapine, which he continues.");
        assertEquals(List.of("Weight gain"), effects(m));
        assertEquals(List.of(), after(m));
    }
}
