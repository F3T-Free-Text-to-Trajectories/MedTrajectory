package uk.ac.kcl.medtraj.extraction.medspacy;

import org.junit.jupiter.api.Test;
import uk.ac.kcl.medtraj.core.model.Certainty;
import uk.ac.kcl.medtraj.core.model.ClinicalNote;
import uk.ac.kcl.medtraj.core.model.DrugClasses;
import uk.ac.kcl.medtraj.core.model.MedicationMention;
import uk.ac.kcl.medtraj.core.model.OntologyConcept;
import uk.ac.kcl.medtraj.core.nlp.ConceptMatcher;
import uk.ac.kcl.medtraj.core.nlp.RuleBasedMedicationExtractor;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class MedSpacyMedicationExtractorTest {

    private static final ConceptMatcher SCOPE = new ConceptMatcher(List.of(
            new OntologyConcept("olanzapine", "Olanzapine", DrugClasses.ANTIPSYCHOTIC, null, "N05AH03", List.of("Zyprexa")),
            new OntologyConcept("aripiprazole", "Aripiprazole", DrugClasses.ANTIPSYCHOTIC, null, "N05AX12", List.of("Abilify")),
            new OntologyConcept("clozapine", "Clozapine", DrugClasses.ANTIPSYCHOTIC, null, "N05AH02", List.of())));

    private static final String TEXT = "Started aripiprazole 10mg once daily. Previously tried olanzapine. "
            + "Clozapine to be considered. Mother was on clozapine.";
    private static final ClinicalNote NOTE = new ClinicalNote("d1", "p1", LocalDate.of(2022, 5, 1), "Event", TEXT);

    private static MedSpacyHit hit(String conceptId, String surface, int from, boolean neg, boolean hyp, boolean hist,
                                   boolean fam) {
        int s = TEXT.indexOf(surface, from);
        int sentStart = Math.max(0, TEXT.lastIndexOf(". ", s) + 2);
        if (TEXT.lastIndexOf(". ", s) < 0) sentStart = 0;
        int sentEnd = TEXT.indexOf('.', s) + 1;
        return new MedSpacyHit(conceptId, s, s + surface.length(), surface, sentStart, sentEnd, null, neg, hyp, hist, fam, false);
    }

    private static final List<MedSpacyHit> HITS = List.of(
            hit("aripiprazole", "aripiprazole", 0, false, false, false, false),
            hit("olanzapine", "olanzapine", 0, false, false, true, false),
            hit("clozapine", "Clozapine", 0, false, true, false, false),
            hit("clozapine", "clozapine", TEXT.indexOf("Mother"), false, false, false, true));

    @Test
    void medspacyDecidesCertaintyAndRulesKeepDoses() {
        MedSpacyMedicationExtractor x = new MedSpacyMedicationExtractor(new RuleBasedMedicationExtractor(), (t, s) -> HITS);
        List<MedicationMention> ms = x.extract(NOTE, SCOPE);

        assertThat(ms).extracting(MedicationMention::conceptId).containsExactly("aripiprazole", "olanzapine", "clozapine");
        MedicationMention ari = ms.get(0);
        assertThat(ari.certainty()).isEqualTo(Certainty.CURRENT);
        assertThat(ari.doseValue()).isEqualTo(10.0);
        assertThat(ari.doseUnit()).isEqualToIgnoringCase("mg");
        assertThat(ms.get(1).certainty()).isEqualTo(Certainty.HISTORICAL);
        assertThat(ms.get(2).certainty()).isEqualTo(Certainty.HYPOTHETICAL);
        assertThat(ms.get(2).start()).isEqualTo(TEXT.indexOf("Clozapine")); // the family mention is dropped
        assertThat(ms).allSatisfy(m -> assertThat(m.extractor()).isEqualTo(x.name()));
    }

    @Test
    void mentionOnlyMedspacyFoundIsKeptWithItsSentence() {
        List<MedSpacyHit> only = new ArrayList<>(HITS);
        MedicationExtractorStub none = new MedicationExtractorStub();
        MedSpacyMedicationExtractor x = new MedSpacyMedicationExtractor(none, (t, s) -> only);
        List<MedicationMention> ms = x.extract(NOTE, SCOPE);
        assertThat(ms).hasSize(3);
        assertThat(ms.get(0).evidence()).isEqualTo("Started aripiprazole 10mg once daily.");
        assertThat(ms.get(0).drugClass()).isEqualTo(DrugClasses.ANTIPSYCHOTIC);
    }

    @Test
    void fallsBackToRulesWhenTheServiceFails() {
        MedSpacyMedicationExtractor x = new MedSpacyMedicationExtractor(new RuleBasedMedicationExtractor(),
                (t, s) -> { throw new IllegalStateException("down"); });
        List<MedicationMention> ms = x.extract(NOTE, SCOPE);
        assertThat(ms).isNotEmpty();
        assertThat(ms).allSatisfy(m -> assertThat(m.extractor()).endsWith("(medspacy-fallback)"));
    }

    @Test
    void convertsPythonCodePointOffsets() {
        String t = "😀 olanzapine"; // one emoji = 1 code point, 2 UTF-16 units
        assertThat(HttpMedSpacyClient.utf16(t, 2)).isEqualTo(3);
        assertThat(t.substring(HttpMedSpacyClient.utf16(t, 2), HttpMedSpacyClient.utf16(t, 12))).isEqualTo("olanzapine");
    }

    private static final class MedicationExtractorStub implements uk.ac.kcl.medtraj.core.nlp.MedicationExtractor {
        public String name() { return "none"; }
        public List<MedicationMention> extract(ClinicalNote n, ConceptMatcher s) { return List.of(); }
    }
}
