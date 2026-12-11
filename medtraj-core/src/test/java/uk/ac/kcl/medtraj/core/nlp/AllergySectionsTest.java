package uk.ac.kcl.medtraj.core.nlp;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AllergySectionsTest {

    private static boolean covered(String text, String word) {
        int at = text.indexOf(word);
        return AllergySections.find(text).stream().anyMatch(s -> s[0] <= at && at + word.length() <= s[1]);
    }

    @Test
    void enumeratedAllergySectionRunsToTheNextHeading() {
        String text = "a) Current medication\nOlanzapine 10mg nocte\n"
                + "b) Allergies and/or side effects\nDrug allergies: Haloperidol - EPSE\nRisperidone - prolactin\n"
                + "c) Physical health\nSertraline 50mg started";
        assertTrue(covered(text, "Haloperidol"));
        assertTrue(covered(text, "Risperidone"));
        assertTrue(!covered(text, "Olanzapine"));
        assertTrue(!covered(text, "Sertraline"));
    }

    @Test
    void headedLinesAndBlankLinesEndTheSection() {
        String text = "Adverse drug reactions: haloperidol (dystonia)\nPlan: continue aripiprazole\n\n"
                + "ADRs\nclozapine - neutropenia\n\nMental state: settled on lorazepam";
        assertTrue(covered(text, "haloperidol"));
        assertTrue(!covered(text, "aripiprazole"));
        assertTrue(covered(text, "clozapine"));
        assertTrue(!covered(text, "lorazepam"));
    }

    @Test
    void ordinaryTextHasNoAllergySection() {
        assertEquals(List.of(), AllergySections.find("Reviewed in clinic. Olanzapine continued.\nNo known side effects."));
    }
}
