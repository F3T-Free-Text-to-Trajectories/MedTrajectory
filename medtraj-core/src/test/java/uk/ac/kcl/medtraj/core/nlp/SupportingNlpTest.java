package uk.ac.kcl.medtraj.core.nlp;

import org.junit.jupiter.api.Test;
import uk.ac.kcl.medtraj.core.TestOntology;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SupportingNlpTest {

    @Test
    void sentenceSplitterHandlesDecimalsAbbreviationsAndLines() {
        String t = "Seen by Dr. Smith today. Risperidone 2.5mg bd.\n- Sertraline 50mg\nPlan: review";
        List<Span> s = TextSegmenter.sentences(t);
        assertEquals(4, s.size());
        assertEquals("Seen by Dr. Smith today.", t.substring(s.get(0).start(), s.get(0).end()));
        assertEquals("Risperidone 2.5mg bd.", t.substring(s.get(1).start(), s.get(1).end()));
    }

    @Test
    void conceptMatcherNormalisesStructuredDrugStrings() {
        ConceptMatcher m = TestOntology.matcher();
        assertEquals("olanzapine", m.normaliseDrug("OLANZAPINE 10MG TABLETS").orElseThrow().id());
        assertEquals("risperidone", m.normaliseDrug("Risperdal Consta 37.5mg").orElseThrow().id());
        assertEquals("haloperidol", m.normaliseDrug("haloperidol-decanoate").orElseThrow().id());
        assertTrue(m.normaliseDrug("Paracetamol 1g").isEmpty());
    }

    @Test
    void matcherRespectsWordBoundaries() {
        ConceptMatcher m = TestOntology.matcher();
        assertTrue(m.find("Nonolanzapinex").isEmpty());
        assertEquals(1, m.find("on clozapine.").size());
    }

    @Test
    void negationDetector() {
        assertTrue(NegationDetector.anyNegated("Denies any weight gain", List.of("weight gain")));
        assertTrue(NegationDetector.anyNegated("Akathisia has now resolved", List.of("akathisia")));
        assertFalse(NegationDetector.anyNegated("Reports weight gain", List.of("weight gain")));
        assertFalse(NegationDetector.anyNegated("No psychosis but marked sedation", List.of("sedation")));
    }

    @Test
    void lexiconPrefersLongestMatch() {
        var hits = ClinicalLexicons.ADHERENCE.findAll("He is non-adherent with medication");
        assertEquals(1, hits.size());
        assertEquals(uk.ac.kcl.medtraj.core.model.Adherence.NON_ADHERENT, hits.get(0).value());
    }
}
