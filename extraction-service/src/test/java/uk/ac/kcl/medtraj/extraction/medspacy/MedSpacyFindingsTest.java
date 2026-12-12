package uk.ac.kcl.medtraj.extraction.medspacy;

import org.junit.jupiter.api.Test;
import uk.ac.kcl.medtraj.core.model.Certainty;
import uk.ac.kcl.medtraj.core.model.ClinicalNote;
import uk.ac.kcl.medtraj.core.model.DiscontinuationReason;
import uk.ac.kcl.medtraj.core.model.DrugClasses;
import uk.ac.kcl.medtraj.core.model.MedicationMention;
import uk.ac.kcl.medtraj.core.model.OntologyConcept;
import uk.ac.kcl.medtraj.core.model.ResponseCategory;
import uk.ac.kcl.medtraj.core.nlp.ConceptMatcher;
import uk.ac.kcl.medtraj.core.nlp.RuleBasedMedicationExtractor;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/** Side effects and response from medSpaCy findings, linked to medications in MEDSPACY mode. */
class MedSpacyFindingsTest {

    private static final ConceptMatcher SCOPE = new ConceptMatcher(List.of(
            c("olanzapine"), c("risperidone"), c("clozapine"), c("haloperidol"), c("aripiprazole"), c("quetiapine")));

    private static OntologyConcept c(String id) {
        return new OntologyConcept(id, Character.toUpperCase(id.charAt(0)) + id.substring(1), DrugClasses.ANTIPSYCHOTIC, null, null, List.of());
    }

    /** A fake service: drugs by name, findings as given; sentences split on ". " and ";" is not a sentence end. */
    private static final class Fake implements MedSpacyClient {
        final List<String[]> findings = new ArrayList<>();   // {kind, value, surface, flags}
        String text;

        Fake f(String kind, String value, String surface, String flags) {
            findings.add(new String[]{kind, value, surface, flags});
            return this;
        }

        static int[] sentence(String text, int at) {
            int s = text.lastIndexOf(". ", at);
            s = s < 0 ? 0 : s + 2;
            int e = text.indexOf(". ", at);
            return new int[]{s, e < 0 ? text.length() : e + 1};
        }

        public List<MedSpacyHit> extract(String t, Collection<OntologyConcept> scope) {
            return analyse(t, scope).hits();
        }

        public MedSpacyResult analyse(String t, Collection<OntologyConcept> scope) {
            List<MedSpacyHit> hits = new ArrayList<>();
            Matcher m = Pattern.compile("(?i)\\b(olanzapine|risperidone|clozapine|haloperidol|aripiprazole|quetiapine)\\b").matcher(t);
            while (m.find()) {
                int[] s = sentence(t, m.start());
                hits.add(new MedSpacyHit(m.group(1).toLowerCase(), m.start(), m.end(), m.group(), s[0], s[1], null,
                        false, false, t.substring(s[0], m.start()).toLowerCase().contains("previously"), false, false));
            }
            List<MedSpacyFinding> out = new ArrayList<>();
            for (String[] f : findings) {
                int at = t.indexOf(f[2]);
                int[] s = sentence(t, at);
                out.add(new MedSpacyFinding(f[0], f[1], at, at + f[2].length(), f[2], s[0], s[1], null,
                        f[3].contains("neg"), f[3].contains("hyp"), f[3].contains("hist"), f[3].contains("fam"), f[3].contains("unc")));
            }
            return new MedSpacyResult(hits, out);
        }
    }

    private static List<MedicationMention> run(String text, Fake fake) {
        return new MedSpacyMedicationExtractor(new RuleBasedMedicationExtractor(), fake)
                .extract(new ClinicalNote("d", "p", LocalDate.of(2024, 1, 1), "Event", text), SCOPE);
    }

    private static MedicationMention get(List<MedicationMention> ms, String id) {
        return ms.stream().filter(m -> m.conceptId().equals(id)).findFirst().orElseThrow();
    }

    private static List<String> se(MedicationMention m) {
        return m.sideEffects().stream().map(s -> (s.negated() ? "no " : "") + s.name()).toList();
    }

    @Test
    void negatedSideEffectStaysOnTheDrugAsADocumentedAbsence() {
        String t = "She denies weight gain on olanzapine.";
        assertThat(se(get(run(t, new Fake().f("side_effect", "Weight gain", "weight gain", "neg")), "olanzapine")))
                .containsExactly("no Weight gain");
    }

    @Test
    void someoneElsesUncertainOrConditionalFindingsAreLeftOut() {
        String t = "On olanzapine. ?akathisia on olanzapine. If no response consider clozapine.";
        List<MedicationMention> ms = run(t, new Fake().f("side_effect", "Sedation", "olanzapine", "fam")
                .f("side_effect", "Akathisia", "akathisia", "hyp").f("response", "NONE", "no response", "hyp"));
        assertThat(ms).allSatisfy(m -> {
            assertThat(m.sideEffects()).isEmpty();
            assertThat(m.response()).isNull();
        });
    }

    @Test
    void aNegatedGoodResponseIsNoResponse() {
        String t = "Risperidone has not helped.";
        assertThat(get(run(t, new Fake().f("response", "GOOD", "helped", "neg")), "risperidone").response())
                .isEqualTo(ResponseCategory.NONE);
    }

    @Test
    void linksToAListAndToTheDrugBeforeInTheSameClause() {
        String t = "Olanzapine and risperidone caused sedation.";
        List<MedicationMention> ms = run(t, new Fake().f("side_effect", "Sedation", "sedation", ""));
        assertThat(se(get(ms, "olanzapine"))).containsExactly("Sedation");
        assertThat(se(get(ms, "risperidone"))).containsExactly("Sedation");

        String u = "Previously on haloperidol, which caused tardive dyskinesia; now on clozapine with good response.";
        List<MedicationMention> ns = run(u, new Fake().f("side_effect", "Tardive dyskinesia", "tardive dyskinesia", "")
                .f("response", "GOOD", "good response", ""));
        assertThat(se(get(ns, "haloperidol"))).containsExactly("Tardive dyskinesia");
        assertThat(se(get(ns, "clozapine"))).isEmpty();
        assertThat(get(ns, "clozapine").response()).isEqualTo(ResponseCategory.GOOD);
    }

    @Test
    void forwardWordsLinkToTheDrugAfter() {
        String t = "Weight gain on olanzapine, good response to clozapine.";
        List<MedicationMention> ms = run(t, new Fake().f("side_effect", "Weight gain", "Weight gain", "")
                .f("response", "GOOD", "good response", ""));
        assertThat(se(get(ms, "olanzapine"))).containsExactly("Weight gain");
        assertThat(get(ms, "clozapine").response()).isEqualTo(ResponseCategory.GOOD);
        assertThat(get(ms, "olanzapine").response()).isNull();
    }

    @Test
    void aReasonForSwitchingGoesToTheDrugBeingReplaced() {
        String t = "Switched from quetiapine to aripiprazole 10mg due to lack of response.";
        List<MedicationMention> ms = run(t, new Fake().f("response", "NONE", "lack of response", ""));
        assertThat(get(ms, "quetiapine").response()).isEqualTo(ResponseCategory.NONE);
        assertThat(get(ms, "quetiapine").discontinuationReason()).isEqualTo(DiscontinuationReason.INEFFECTIVE);
        assertThat(get(ms, "aripiprazole").response()).isNull();
    }

    @Test
    void aFindingInTheNextSentenceGoesToTheSingleDrugBefore() {
        String t = "Started olanzapine 10mg. Has since gained weight.";
        MedicationMention m = get(run(t, new Fake().f("side_effect", "Weight gain", "gained weight", "")), "olanzapine");
        assertThat(se(m)).containsExactly("Weight gain");
        assertThat(m.evidence()).endsWith("Has since gained weight.");
    }

    @Test
    void stoppingForASideEffectGivesTheReason() {
        String t = "Clozapine stopped due to neutropenia.";
        MedicationMention m = get(run(t, new Fake().f("side_effect", "Neutropenia", "neutropenia", "")), "clozapine");
        assertThat(se(m)).containsExactly("Neutropenia");
        assertThat(m.discontinuationReason()).isEqualTo(DiscontinuationReason.ADVERSE_EFFECT);
    }

    @Test
    void medSpacyFindingsReplaceTheRulesButAnOlderServiceKeepsThem() {
        String t = "Weight gain on olanzapine.";
        // the service found nothing: the rules' side effect is not used
        assertThat(get(run(t, new Fake()), "olanzapine").sideEffects()).isEmpty();
        // a service without findings support: the rules' side effects stay
        MedSpacyClient old = (text, scope) -> new Fake().analyse(text, scope).hits();
        MedicationMention m = new MedSpacyMedicationExtractor(new RuleBasedMedicationExtractor(), old)
                .extract(new ClinicalNote("d", "p", LocalDate.of(2024, 1, 1), "Event", t), SCOPE).get(0);
        assertThat(se(m)).containsExactly("Weight gain");
        assertThat(m.certainty()).isEqualTo(Certainty.CURRENT);
    }

    @Test
    void aLabelledSideEffectTheVocabularyLacksIsNamedOther() {
        String text = "Has developed one side effect (blood dyscrasia) on clozapine.";
        MedicationMention m = get(run(text, new Fake().f("side_effect", "OTHER", "blood dyscrasia", "")), "clozapine");
        assertThat(m.assertedSideEffects()).extracting(s -> s.name()).containsExactly("Other: blood dyscrasia");
        // the service's OTHER span that is a known side effect gets its own name; one that names nothing is dropped
        String known = "Side effects such as weight gain on olanzapine.";
        assertThat(get(run(known, new Fake().f("side_effect", "OTHER", "weight gain", "")), "olanzapine").assertedSideEffects())
                .extracting(s -> s.name()).containsExactly("Weight gain");
        String none = "No side effects (none reported) on olanzapine.";
        assertThat(get(run(none, new Fake().f("side_effect", "OTHER", "none reported", "")), "olanzapine").sideEffects()).isEmpty();
    }

    @Test
    void aDeniedFindingIsNotCarriedToThePreviousSentencesDrug() {
        String text = "Started olanzapine. The other side effects did not include weight gain.";
        MedicationMention m = get(run(text, new Fake().f("side_effect", "Weight gain", "weight gain", "neg")), "olanzapine");
        assertThat(m.sideEffects()).isEmpty();
        String asserted = "Started olanzapine. Has since gained weight.";
        assertThat(get(run(asserted, new Fake().f("side_effect", "Weight gain", "gained weight", "")), "olanzapine")
                .assertedSideEffects()).hasSize(1);
    }
}
