package uk.ac.kcl.medtraj.core.nlp;

import org.junit.jupiter.api.Test;
import uk.ac.kcl.medtraj.core.TestOntology;
import uk.ac.kcl.medtraj.core.model.Adherence;
import uk.ac.kcl.medtraj.core.model.Certainty;
import uk.ac.kcl.medtraj.core.model.ClinicalNote;
import uk.ac.kcl.medtraj.core.model.DiscontinuationReason;
import uk.ac.kcl.medtraj.core.model.MedicationAction;
import uk.ac.kcl.medtraj.core.model.MedicationMention;
import uk.ac.kcl.medtraj.core.model.ResponseCategory;
import uk.ac.kcl.medtraj.core.model.SideEffectFinding;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class RuleBasedMedicationExtractorTest {

    private final RuleBasedMedicationExtractor extractor = new RuleBasedMedicationExtractor();
    private final ConceptMatcher scope = TestOntology.matcher();

    private List<MedicationMention> run(String text) {
        return extractor.extract(new ClinicalNote("d1", "p1", LocalDate.of(2021, 3, 1), "Progress note", text), scope);
    }

    private MedicationMention only(String text) {
        List<MedicationMention> m = run(text);
        assertEquals(1, m.size(), "expected one mention in: " + text);
        return m.get(0);
    }

    private MedicationMention find(List<MedicationMention> ms, String conceptId) {
        return ms.stream().filter(m -> m.conceptId().equals(conceptId)).findFirst()
                .orElseThrow(() -> new AssertionError("no mention of " + conceptId));
    }

    @Test
    void extractsDoseFrequencyAndRoute() {
        MedicationMention m = only("Olanzapine 10mg nocte orally.");
        assertEquals("olanzapine", m.conceptId());
        assertEquals("10mg", m.dose());
        assertEquals(10.0, m.doseValue(), 0.001);
        assertEquals("mg", m.doseUnit());
        assertEquals("at night", m.frequency());
        assertEquals("oral", m.route());
        assertEquals(Certainty.CURRENT, m.certainty());
        assertEquals("Olanzapine", m.matchedText());
    }

    @Test
    void switchAssignsFromAndToWithReasonOnTheStoppedDrug() {
        List<MedicationMention> ms = run("Switched from olanzapine to aripiprazole due to weight gain.");
        MedicationMention olz = find(ms, "olanzapine");
        MedicationMention ari = find(ms, "aripiprazole");
        assertEquals(MedicationAction.SWITCH_FROM, olz.action());
        assertEquals(MedicationAction.SWITCH_TO, ari.action());
        assertEquals("Weight gain", olz.assertedSideEffects().get(0).name());
        assertEquals(DiscontinuationReason.ADVERSE_EFFECT, olz.discontinuationReason());
        assertTrue(ari.sideEffects().isEmpty());
    }

    @Test
    void separatesStopAndStartInOneSentence() {
        List<MedicationMention> ms = run("Olanzapine was stopped due to sedation and aripiprazole 10mg was started.");
        MedicationMention olz = find(ms, "olanzapine");
        MedicationMention ari = find(ms, "aripiprazole");
        assertEquals(MedicationAction.STOP, olz.action());
        assertEquals(DiscontinuationReason.ADVERSE_EFFECT, olz.discontinuationReason());
        assertEquals("Sedation", olz.sideEffects().get(0).name());
        assertEquals(MedicationAction.START, ari.action());
        assertEquals("10mg", ari.dose());
        assertNull(olz.dose());
    }

    @Test
    void negatedSideEffectsAreNotAsserted() {
        MedicationMention m = only("No tremor, rigidity or akathisia on risperidone.");
        assertEquals(3, m.sideEffects().size());
        assertTrue(m.sideEffects().stream().allMatch(SideEffectFinding::negated));
        assertTrue(m.assertedSideEffects().isEmpty());
    }

    @Test
    void negationIsScopedByConjunctions() {
        MedicationMention m = only("On risperidone, no tremor but reports akathisia.");
        assertTrue(m.sideEffects().stream().filter(s -> s.name().equals("Tremor")).allMatch(SideEffectFinding::negated));
        assertEquals("Akathisia", m.assertedSideEffects().get(0).name());
    }

    @Test
    void detectsInadequateResponse() {
        MedicationMention m = only("Poor response to risperidone despite 6mg daily; persistent auditory hallucinations.");
        assertEquals(ResponseCategory.NONE, m.response());
        assertEquals("6mg", m.dose());
        assertEquals("once daily", m.frequency());
    }

    @Test
    void detectsGoodResponse() {
        assertEquals(ResponseCategory.GOOD, only("Good response to clozapine, mental state much improved.").response());
    }

    @Test
    void longerResponseCueWins() {
        assertEquals(ResponseCategory.NONE, only("No improvement since starting haloperidol.").response());
        assertEquals(ResponseCategory.PARTIAL, only("Partial response to aripiprazole so far.").response());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {
            "Was wondering if Sulpiride could be better as he had tried it once.",
            "Mother wondered whether sulpiride might help.",
            "He asked whether he could go back on sulpiride.",
            "Keen to try sulpiride.",
            "Interested in trying sulpiride.",
            "Sulpiride could be an option.",
            "Sulpiride might be worth a try.",
            "Query sulpiride.",
            "?sulpiride",
            "Not sure whether sulpiride would suit him."})
    void wonderingAskingAndQueriedMentionsAreHypothetical(String text) {
        assertEquals(Certainty.HYPOTHETICAL, only(text).certainty(), text);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {
            "Continues on sulpiride 200mg bd, wondering if it is helping.",
            "Sulpiride 200mg bd, asked about side effects.",
            "Started sulpiride 200mg bd today, keen to try it."})
    void directionalCuesDoNotReachBackToCurrentMedication(String text) {
        assertEquals(Certainty.CURRENT, only(text).certainty(), text);
    }

    @Test
    void directionalCueTakesOnlyTheMedicationInItsClause() {
        List<MedicationMention> ms = run("He is on olanzapine 10mg, and asked about sulpiride.");
        assertEquals(Certainty.CURRENT, ms.get(0).certainty());
        assertEquals(Certainty.HYPOTHETICAL, ms.get(1).certainty());
    }

    @Test
    void treatmentHistoryListIsHistoricalAndOnlyTheCurrentMentionIsCurrent() {
        List<MedicationMention> ms = run("According to her notes she has been treated with Sertraline, Olanzapine and "
                + "Aripiprazole only over the years.  She is currently on 2.5 mg Aripiprazole mane and was previously on 5 mg "
                + "but felt that dose made her more unwell.  She described 2.5 mg as a wonder drug.  She had previously been "
                + "on Olanzapine up to 22.5 mg daily, however, she said this at that dose had caused excess sedation.");
        assertEquals(List.of(Certainty.HISTORICAL, Certainty.HISTORICAL, Certainty.HISTORICAL, Certainty.CURRENT, Certainty.HISTORICAL),
                ms.stream().map(MedicationMention::certainty).toList());
        MedicationMention current = ms.get(3);
        assertEquals("aripiprazole", current.conceptId());
        assertEquals(2.5, current.doseValue());
        assertEquals(List.of("Sedation"), ms.get(4).sideEffects().stream().map(SideEffectFinding::name).toList());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource(delimiter = '|', value = {
            "He was previously on olanzapine but is now on clozapine.|HISTORICAL,CURRENT",
            "He is on the ward and previously took olanzapine.|HISTORICAL",
            "Has been on clozapine for 3 years.|CURRENT",
            "Over the years she has tried sertraline and haloperidol.|HISTORICAL,HISTORICAL",
            "She remains on clozapine, which she has taken over the years.|CURRENT",
            "Not currently on clozapine.|NEGATED", "He is not on olanzapine.|NEGATED",
            "In 2019 he was switched from risperidone to aripiprazole.|HISTORICAL,HISTORICAL",
            "Started olanzapine 2 weeks ago, tolerating it well.|CURRENT",
            "She is currently on sertraline 100mg, which was started last year.|CURRENT",
            "Last year she stopped her clozapine but she is now on olanzapine.|HISTORICAL,CURRENT",
            "Three months ago clozapine was increased.|HISTORICAL",
            "Unsure whether to restart clozapine.|HYPOTHETICAL"})
    void presentTenseCuesKeepOnlyTheirOwnMedicationCurrent(String text, String expected) {
        assertEquals(List.of(expected.split(",")), run(text).stream().map(m -> m.certainty().name()).toList(), text);
    }

    @Test
    void doseChangeTakesTheNewDoseIncludingFromTheNextSentence() {
        MedicationMention m = only("She stated that at the end of last year she tried to reduce her Sertraline because she "
                + "wondered whether it related to the abdominal pain she was suffering from.  She reduced the dose from 60 mg to 40 mg.");
        assertEquals(Certainty.HISTORICAL, m.certainty());     // an event placed at the end of last year
        assertEquals(MedicationAction.DECREASE, m.action());
        assertEquals(40.0, m.doseValue());
        assertTrue(m.evidence().endsWith("from 60 mg to 40 mg."), m.evidence());

        assertEquals(40.0, only("She reduced her Sertraline from 60 mg to 40 mg.").doseValue());
        MedicationMention up = only("Olanzapine from 10mg to 15mg nocte.");
        assertEquals(15.0, up.doseValue());
        assertEquals(MedicationAction.INCREASE, up.action());
        assertEquals(10.0, only("Olanzapine 10mg nocte. Mood improved, the dose was well tolerated.").doseValue());
    }

    @Test
    void hypotheticalMentionsAreFlagged() {
        MedicationMention m = only("Discussed starting clozapine with the team.");
        assertEquals(Certainty.HYPOTHETICAL, m.certainty());
    }

    @Test
    void historicalCueAppliesToCoordinatedList() {
        List<MedicationMention> ms = run("Previously on haloperidol and risperidone.");
        assertEquals(2, ms.size());
        assertTrue(ms.stream().allMatch(m -> m.certainty() == Certainty.HISTORICAL));
    }

    @Test
    void listSharesTheAction() {
        List<MedicationMention> ms = run("Olanzapine, sertraline and lorazepam were continued.");
        assertEquals(3, ms.size());
        assertTrue(ms.stream().allMatch(m -> m.action() == MedicationAction.CONTINUE));
    }

    @Test
    void declinedMedicationIsNegated() {
        MedicationMention m = only("He declined clozapine.");
        assertEquals(Certainty.NEGATED, m.certainty());
        assertEquals(Adherence.REFUSED, m.adherence());
    }

    @Test
    void outcomeInFollowingSentenceIsCarriedWithLowerConfidence() {
        List<MedicationMention> ms = run("Started aripiprazole 15mg. Since then he has developed akathisia.");
        assertEquals(1, ms.size());
        MedicationMention m = ms.get(0);
        assertEquals(MedicationAction.START, m.action());
        assertEquals("Akathisia", m.assertedSideEffects().get(0).name());
        assertTrue(m.confidence() < 0.7);
    }

    @Test
    void carryStopsAtParagraphBreak() {
        MedicationMention m = only("Started aripiprazole 15mg.\n\nMother reports she has been restless at home.");
        assertTrue(m.sideEffects().isEmpty());
    }

    @Test
    void brandInParenthesesIsNotDoubleCounted() {
        MedicationMention m = only("Started Zyprexa (olanzapine) 5mg.");
        assertEquals("olanzapine", m.conceptId());
        assertEquals("5mg", m.dose());
    }

    @Test
    void outOfScopeMedicationsAreIgnored() {
        ConceptMatcher apOnly = new ConceptMatcher(List.of(TestOntology.concept("olanzapine")));
        List<MedicationMention> ms = extractor.extract(
                new ClinicalNote("d", "p", LocalDate.now(), "n", "Sertraline 50mg and olanzapine 5mg."), apOnly);
        assertEquals(1, ms.size());
        assertEquals("olanzapine", ms.get(0).conceptId());
    }

    @Test
    void sideEffectWordsDoNotTriggerDoseChanges() {
        MedicationMention m = only("Olanzapine 15mg, reports increased appetite.");
        assertEquals(MedicationAction.MENTION, m.action());
        assertEquals("Increased appetite", m.assertedSideEffects().get(0).name());
    }

    @Test
    void stoppingTakingIsNonAdherence() {
        MedicationMention m = only("He stopped taking his risperidone.");
        assertEquals(MedicationAction.STOP, m.action());
        assertEquals(Adherence.NON_ADHERENT, m.adherence());
        assertEquals(DiscontinuationReason.NON_ADHERENCE, m.discontinuationReason());
    }

    @Test
    void doseIncrease() {
        MedicationMention m = only("Aripiprazole increased to 20mg.");
        assertEquals(MedicationAction.INCREASE, m.action());
        assertEquals("20mg", m.dose());
    }

    @Test
    void depotRouteAndFrequency() {
        MedicationMention m = only("Commenced haloperidol decanoate 50mg monthly depot.");
        assertEquals("haloperidol", m.conceptId());
        assertEquals(MedicationAction.START, m.action());
        assertEquals("monthly", m.frequency());
        assertEquals("depot / LAI", m.route());
    }

    @Test
    void offsetsPointIntoTheOriginalText() {
        String text = "Plan:\n- Continue sertraline 100mg mane.\n- Lorazepam 1mg PRN.";
        List<MedicationMention> ms = run(text);
        assertEquals(2, ms.size());
        for (MedicationMention m : ms) {
            assertEquals(m.matchedText(), text.substring(m.start(), m.end()));
            assertEquals(m.evidence(), text.substring(m.evidenceStart(), m.evidenceEnd()));
        }
        assertEquals(MedicationAction.CONTINUE, find(ms, "sertraline").action());
        assertEquals("as required", find(ms, "lorazepam").frequency());
    }

    @Test
    void indicationIsNotTreatedAsOutcomeOfNewDrug() {
        List<MedicationMention> ms = run("Procyclidine started due to stiffness on haloperidol.");
        MedicationMention pro = find(ms, "procyclidine");
        MedicationMention hal = find(ms, "haloperidol");
        assertTrue(pro.sideEffects().isEmpty());
        assertEquals("Extrapyramidal symptoms", hal.assertedSideEffects().get(0).name());
    }

    @Test
    void conditionalResponseIsNotADocumentedResponse() {
        List<MedicationMention> ms = run("Remains on haloperidol 5mg with good effect. Consider clozapine if no response to current treatment.");
        assertEquals(ResponseCategory.GOOD, find(ms, "haloperidol").response());
        MedicationMention cloz = find(ms, "clozapine");
        assertEquals(Certainty.HYPOTHETICAL, cloz.certainty());
        assertNull(cloz.response());
    }

    @Test
    void conditionalCueDoesNotMarkCurrentDrugAsFailing() {
        MedicationMention m = only("Continue olanzapine; review dose if no improvement.");
        assertNull(m.response());
    }

    @Test
    void observationsKeepWhereTheirMentionStartsSoTheTimelineCanPointAtIt() {
        String text = "Seen today. Started aripiprazole 10mg.";
        MedicationMention m = run(text).get(0);
        var o = uk.ac.kcl.medtraj.core.analytics.MedicationObservation.fromMention("p1", LocalDate.of(2021, 3, 1), "d1", m);
        assertEquals(text.indexOf("aripiprazole"), o.mentionStart());
    }

    @Test
    void aStateSinceAnEarlierStopIsHistorical() {
        // weight gain "since stopping" olanzapine: stopped at some earlier date, not on the note's date
        for (String text : List.of("Back pain exacerbated by weight gain since stopping olanzapine injections.",
                "Mood has been lower since coming off sertraline.")) {
            assertEquals(Certainty.HISTORICAL, only(text).certainty(), text);
        }
        // a stop on the note's own date stays current
        assertEquals(Certainty.CURRENT, only("Olanzapine stopped today because of weight gain.").certainty());
    }

    @Test
    void aRequestAndADrugNamedForComparisonAreNotCurrentTreatment() {
        // (a request to stop is left to RequestedChanges, which keeps the drug current: RequestsAndOtherSideEffectsTest)
        List<MedicationMention> ms = run("Wants to try aripiprazole. She noted one side effect "
                + "(neutropenia) which she knew was also associated with clozapine.");
        assertEquals(List.of(Certainty.HYPOTHETICAL, Certainty.HYPOTHETICAL),
                ms.stream().map(MedicationMention::certainty).toList());
        // only the drug right after a comparison cue, not the patient's own drug after it
        List<MedicationMention> unlike = run("Unlike olanzapine, aripiprazole has not caused weight gain.");
        assertEquals(Certainty.HYPOTHETICAL, unlike.get(0).certainty());
        assertEquals(Certainty.CURRENT, unlike.get(1).certainty());
        // plain "associated with" too: a drug named in discussion (decision of 12 Dec)
        assertEquals(Certainty.HYPOTHETICAL, only("Weight gain associated with olanzapine was discussed.").certainty());
    }
}
