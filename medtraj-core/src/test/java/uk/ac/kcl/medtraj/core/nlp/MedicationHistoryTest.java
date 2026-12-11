package uk.ac.kcl.medtraj.core.nlp;

import org.junit.jupiter.api.Test;
import uk.ac.kcl.medtraj.core.TestOntology;
import uk.ac.kcl.medtraj.core.model.Certainty;
import uk.ac.kcl.medtraj.core.model.ClinicalNote;
import uk.ac.kcl.medtraj.core.model.MedicationMention;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

class MedicationHistoryTest {

    /** Synthetic medication review laid out as dated lines, newest first. */
    static final String REVIEW = String.join("\n",
            "Medication review",
            "",
            "Current - clozapine 400mg nocte, tolerating well, settled on the ward.",
            "",
            "Feb & March 2017 - Haloperidol depot 50mg monthly, little response. Lorazepam PRN.",
            "",
            "Dec - Jan 2017 - Olanzapine (poor adherence), sodium valproate, limited response.",
            "",
            "Oct 2016 - Aripiprazole 15mg mane and lithium 600mg nocte",
            "ADMISSION - admitted from the general hospital with dehydration; refused sertraline.",
            "",
            "2013 - Aripiprazole 5mg, lithium 600mg",
            "",
            "ADMISSION 2007 - Risperidone 4mg nocte",
            "",
            "Plan: continue clozapine, bloods weekly.");
    static final LocalDate REVIEW_DATE = LocalDate.of(2017, 4, 20);

    private static List<MedicationMention> extracted(String text, LocalDate date) {
        List<MedicationMention> raw = new RuleBasedMedicationExtractor().extract(
                new ClinicalNote("d1", "p1", date, "Medication review", text), TestOntology.matcher());
        return MedicationHistory.labelHistory(raw, text, date);
    }

    private static Certainty labelOf(List<MedicationMention> ms, String text, String phrase) {
        int at = text.indexOf(phrase);
        return ms.stream().filter(m -> m.start() >= at && m.start() < at + phrase.length()).findFirst()
                .orElseThrow(() -> new AssertionError("no mention in: " + phrase)).certainty();
    }

    @Test
    void findsTheDatedLinesButNotTheCurrentOrPlanLines() {
        List<MedicationHistory.Line> lines = MedicationHistory.find(REVIEW);
        assertEquals(List.of(LocalDate.of(2017, 2, 15), LocalDate.of(2016, 12, 15), LocalDate.of(2016, 10, 15),
                LocalDate.of(2013, 7, 1), LocalDate.of(2007, 7, 1)),
                lines.stream().map(MedicationHistory.Line::periodStart).toList());
        int current = REVIEW.indexOf("clozapine 400mg"), plan = REVIEW.indexOf("Plan:");
        assertTrue(lines.stream().noneMatch(l -> l.covers(current, current + 9) || l.covers(plan, plan + 5)));
        // the undated admission line under "Oct 2016" belongs to that period
        int refused = REVIEW.indexOf("refused sertraline");
        assertTrue(lines.get(2).covers(refused, refused + 18));
    }

    @Test
    void mentionsInTheHistoryAreHistoricalAtTheNotesDate() {
        List<MedicationMention> ms = extracted(REVIEW, REVIEW_DATE);
        assertEquals(Certainty.CURRENT, labelOf(ms, REVIEW, "Current - clozapine"));
        assertEquals(Certainty.HISTORICAL, labelOf(ms, REVIEW, "Olanzapine (poor"));
        assertEquals(Certainty.HISTORICAL, labelOf(ms, REVIEW, "Aripiprazole 15mg"));
        assertEquals(Certainty.HISTORICAL, labelOf(ms, REVIEW, "Aripiprazole 5mg"));
        assertEquals(Certainty.HISTORICAL, labelOf(ms, REVIEW, "Risperidone 4mg"));
        assertEquals(Certainty.CURRENT, labelOf(ms, REVIEW, "Plan: continue clozapine"));
        // a refusal is still a refusal, not a past exposure
        Certainty refused = labelOf(ms, REVIEW, "refused sertraline");
        assertNotEquals(Certainty.CURRENT, refused);
        assertNotEquals(Certainty.HISTORICAL, refused);
        // none of the history counts as exposure
        assertEquals(Set.of("clozapine"), ms.stream().filter(m -> m.certainty().countsAsExposure())
                .map(MedicationMention::conceptId).collect(Collectors.toSet()));
    }

    @Test
    void aLineAboutTheLastMonthIsLeftAlone() {
        List<MedicationMention> ms = extracted(REVIEW, LocalDate.of(2017, 3, 1));
        assertEquals(Certainty.CURRENT, labelOf(ms, REVIEW, "Haloperidol depot"));
        assertEquals(Certainty.HISTORICAL, labelOf(ms, REVIEW, "Olanzapine (poor"));
    }

    @Test
    void ordinaryNotesAreLeftAlone() {
        assertTrue(MedicationHistory.find("Seen today. Started olanzapine 5mg nocte.\nReview in 2 weeks - sooner if needed.").isEmpty());
        assertTrue(MedicationHistory.find("13/03/2016 - started olanzapine").isEmpty());
        assertTrue(MedicationHistory.find("May need to - consider depot").isEmpty());
        assertTrue(MedicationHistory.find("Olanzapine 10mg - 2 tablets").isEmpty());
        String note = "Started olanzapine 10mg nocte.";
        assertTrue(extracted(note, REVIEW_DATE).stream().allMatch(m -> m.certainty() == Certainty.CURRENT));
    }

    @Test
    void periodStarts() {
        assertEquals(LocalDate.of(2009, 11, 15), MedicationHistory.periodStart("Nov 2009 – Jan 2010"));
        assertEquals(LocalDate.of(2016, 11, 15), MedicationHistory.periodStart("Nov & Dec 2016"));
        assertEquals(LocalDate.of(2014, 7, 1), MedicationHistory.periodStart("2014 - 2015"));
        assertNull(MedicationHistory.periodStart("Sept"));
    }
}
