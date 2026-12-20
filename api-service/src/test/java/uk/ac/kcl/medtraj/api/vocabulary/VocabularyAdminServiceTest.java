package uk.ac.kcl.medtraj.api.vocabulary;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.web.server.ResponseStatusException;
import uk.ac.kcl.medtraj.api.dictionary.ConceptMappingRepository;
import uk.ac.kcl.medtraj.api.dictionary.DictionaryConcept;
import uk.ac.kcl.medtraj.api.dictionary.DictionaryConceptRepository;
import uk.ac.kcl.medtraj.api.ontology.MedicationConcept;
import uk.ac.kcl.medtraj.api.ontology.MedicationConceptRepository;
import uk.ac.kcl.medtraj.core.nlp.Vocabulary;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Phase 3 of docs/EDITABLE-CONCEPTS.md: what administrators may change, and the safeguards. */
@DataJpaTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:vocabularyadmin;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.jpa.hibernate.ddl-auto=create-drop"})
class VocabularyAdminServiceTest {

    @org.springframework.context.annotation.Configuration
    @org.springframework.boot.autoconfigure.EnableAutoConfiguration
    @org.springframework.boot.autoconfigure.domain.EntityScan(basePackageClasses = {VocabularyConcept.class,
            DictionaryConcept.class, MedicationConcept.class})
    @org.springframework.data.jpa.repository.config.EnableJpaRepositories(basePackageClasses = {
            VocabularyConceptRepository.class, DictionaryConceptRepository.class, MedicationConceptRepository.class})
    static class Config {
    }

    @Autowired VocabularyConceptRepository concepts;
    @Autowired VocabularyPhraseRepository phrases;
    @Autowired VocabularyStateRepository states;
    @Autowired MedicationConceptRepository medications;
    @Autowired DictionaryConceptRepository dictionary;
    @Autowired ConceptMappingRepository mappings;

    final AtomicLong mentions = new AtomicLong();
    boolean released;
    VocabularyService vocabulary;
    VocabularyAdminService admin;

    @BeforeEach
    void setUp() {
        vocabulary = new VocabularyService(concepts, phrases, states);
        vocabulary.seed();
        MedicationConcept clozapine = new MedicationConcept();
        clozapine.setId("clozapine");
        clozapine.setName("Clozapine");
        clozapine.setDrugClass("Antipsychotic");
        clozapine.setSynonyms(new java.util.ArrayList<>(List.of("Clozaril")));
        medications.save(clozapine);
        admin = new VocabularyAdminService(concepts, phrases, vocabulary, medications, dictionary, mappings,
                new VocabularyUsage() {
                    public long mentions(String label) { return mentions.get(); }
                    public boolean inRelease(String id) { return released; }
                });
    }

    @Test
    void anAddedSideEffectIsMatchedByEveryExtractorAndInTheDictionary() {
        int before = vocabulary.version();
        admin.addSideEffect(new VocabularyAdminService.NewSideEffect("hiccups", "Repeated involuntary spasms of the diaphragm",
                List.of("Hiccup", "singultus")), "admin");
        assertThat(vocabulary.version()).isGreaterThan(before);
        VocabularyConcept c = concepts.findById("hiccups").orElseThrow();
        assertThat(c.getLabel()).isEqualTo("Hiccups");
        assertThat(c.isSystem()).isFalse();
        assertThat(dictionary.findById("hiccups")).hasValueSatisfying(d -> {
            assertThat(d.getKind()).isEqualTo(DictionaryConcept.Kind.SIDE_EFFECT);
            assertThat(d.getDefinition()).startsWith("Repeated");
        });
        assertThat(vocabulary.snapshot().sideEffects()).contains(
                new Vocabulary.Term("Hiccups", Vocabulary.phraseRegex("hiccup")),
                new Vocabulary.Term("Hiccups", Vocabulary.phraseRegex("singultus")));
        assertThat(vocabulary.sideEffectIdsByLabel()).containsEntry("hiccups", "hiccups");
    }

    @Test
    void phrasesThatWouldDamageExtractionAreRefused() {
        assertRefused(() -> admin.addPhrase("sedation", "zz", "admin"), "too short");
        assertRefused(() -> admin.addPhrase("sedation", "patient", "admin"), "too common");
        assertRefused(() -> admin.addPhrase("sedation", "clozaril haze", "admin"), "medication name \"Clozaril\"");
        assertRefused(() -> admin.addPhrase("sedation", "Weight  Gain", "admin"), "the side effect \"Weight gain\"");
        assertRefused(() -> admin.addPhrase("sedation", "drowsy", "admin"), "already found for Sedation");
        assertRefused(() -> admin.addPhrase("sedation", "stable", "admin"), "the response \"Good\"");
        assertRefused(() -> admin.addPhrase("response:good", "drooling", "admin"), "the side effect \"Hypersalivation\"");
        assertRefused(() -> admin.addSideEffect(new VocabularyAdminService.NewSideEffect("Sedation", null, List.of("knocked out")), "a"),
                "already a side effect called");
        assertRefused(() -> admin.addSideEffect(new VocabularyAdminService.NewSideEffect("Other: itch", null, List.of("itchy")), "a"),
                "reserved");
        assertRefused(() -> admin.addSideEffect(new VocabularyAdminService.NewSideEffect("Itch", null, List.of()), "a"),
                "at least one phrase");
        assertThat(concepts.existsById("itch")).isFalse();

        admin.addPhrase("sedation", "Knocked-out", "admin");               // stored as typed, normalised
        assertThat(vocabulary.snapshot().sideEffects()).last()
                .isEqualTo(new Vocabulary.Term("Sedation", Vocabulary.phraseRegex("knocked out")));
        assertRefused(() -> admin.addPhrase("sedation", "knocked out", "admin"), "already found for Sedation");
        admin.addPhrase("response:none", "made no difference", "admin");   // responses take phrases too
        assertThat(vocabulary.snapshot().responses()).last().isEqualTo(new Vocabulary.Term("NONE", Vocabulary.phraseRegex("made no difference")));
    }

    @Test
    void builtInPatternsAreSwitchedOffNotRemovedAndAddedPhrasesCanBeRemoved() {
        VocabularyPhrase stable = phrases.findAll().stream().filter(p -> p.getText().equals("stable")).findFirst().orElseThrow();
        assertRefused(() -> admin.deletePhrase(stable.getId(), "admin"), "switch them off");
        admin.setPhraseActive(stable.getId(), false, "admin");
        assertThat(vocabulary.snapshot().responses()).noneMatch(t -> t.regex().equals("stable"));
        admin.addPhrase("sedation", "stable", "admin");                     // no longer another concept's phrase
        assertRefused(() -> admin.setPhraseActive(stable.getId(), true, "admin"), "now a phrase of the side effect \"Sedation\"");
    }

    @Test
    void anAddedPhraseCanBeRemovedAndABuiltInSwitchedBackOn() {
        VocabularyPhrase stable = phrases.findAll().stream().filter(p -> p.getText().equals("stable")).findFirst().orElseThrow();
        admin.setPhraseActive(stable.getId(), false, "admin");
        admin.setPhraseActive(stable.getId(), true, "admin");
        assertThat(vocabulary.snapshot().responses()).anyMatch(t -> t.regex().equals("stable"));
        admin.addPhrase("tremor", "trembling", "admin");
        VocabularyPhrase added = phrases.findAll().stream().filter(p -> p.getText().equals("trembling")).findFirst().orElseThrow();
        admin.deletePhrase(added.getId(), "admin");
        assertThat(phrases.findById(added.getId())).isEmpty();
    }

    @Test
    void builtInConceptsStayAndAddedOnesFollowTheirUse() {
        assertRefused(() -> admin.setConceptActive("sedation", false, "admin"), "cannot be deactivated");
        assertRefused(() -> admin.deleteConcept("sedation", "admin"), "cannot be deleted");
        assertRefused(() -> admin.updateConcept("sedation", new VocabularyAdminService.ConceptChange("Drowsiness", null), "admin"),
                "label cannot change");
        admin.updateConcept("sedation", new VocabularyAdminService.ConceptChange(null, "Excessive sleepiness"), "admin");
        assertThat(concepts.findById("sedation").orElseThrow().getDefinition()).isEqualTo("Excessive sleepiness");

        admin.addSideEffect(new VocabularyAdminService.NewSideEffect("Hiccups", null, List.of("hiccup")), "admin");
        admin.updateConcept("hiccups", new VocabularyAdminService.ConceptChange("Persistent hiccups", null), "admin");
        assertThat(concepts.findById("hiccups").orElseThrow().getLabel()).isEqualTo("Persistent hiccups");   // id kept
        assertThat(dictionary.findById("hiccups").orElseThrow().getLabel()).isEqualTo("Persistent hiccups");

        mentions.set(3);                                                    // now notes record it
        assertRefused(() -> admin.updateConcept("hiccups", new VocabularyAdminService.ConceptChange("Singultus", null), "admin"),
                "3 mentions record it");
        assertRefused(() -> admin.deleteConcept("hiccups", "admin"), "deactivate it instead");
        admin.setConceptActive("hiccups", false, "admin");
        assertThat(vocabulary.snapshot().sideEffects()).noneMatch(t -> t.value().equals("Persistent hiccups"));
        assertThat(dictionary.findById("hiccups").orElseThrow().getStatus()).isEqualTo(DictionaryConcept.Status.DEPRECATED);
        assertRefused(() -> admin.addPhrase("hiccups", "singultus", "admin"), "Reactivate");
        admin.setConceptActive("hiccups", true, "admin");
        assertThat(dictionary.findById("hiccups").orElseThrow().getStatus()).isEqualTo(DictionaryConcept.Status.ACTIVE);

        mentions.set(0);
        released = true;
        assertRefused(() -> admin.deleteConcept("hiccups", "admin"), "a dictionary release includes it");
        released = false;
        admin.deleteConcept("hiccups", "admin");
        assertThat(concepts.existsById("hiccups")).isFalse();
        assertThat(dictionary.existsById("hiccups")).isFalse();
        assertThat(phrases.findAll()).noneMatch(p -> p.getConceptId().equals("hiccups"));
    }

    private static void assertRefused(Runnable r, String message) {
        if (message == null) {
            r.run();
            return;
        }
        assertThatThrownBy(r::run).isInstanceOf(ResponseStatusException.class).hasMessageContaining(message);
    }
}
