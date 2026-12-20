package uk.ac.kcl.medtraj.api.vocabulary;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import uk.ac.kcl.medtraj.common.pipeline.VocabularySnapshot;
import uk.ac.kcl.medtraj.core.model.ConceptIds;
import uk.ac.kcl.medtraj.core.nlp.Vocabulary;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:vocabulary;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.jpa.hibernate.ddl-auto=create-drop"})
class VocabularyServiceTest {

    @org.springframework.context.annotation.Configuration
    @org.springframework.boot.autoconfigure.EnableAutoConfiguration
    @org.springframework.boot.autoconfigure.domain.EntityScan(basePackageClasses = VocabularyConcept.class)
    @org.springframework.data.jpa.repository.config.EnableJpaRepositories(basePackageClasses = VocabularyConceptRepository.class)
    static class Config {
    }

    @Autowired VocabularyConceptRepository concepts;
    @Autowired VocabularyPhraseRepository phrases;
    @Autowired VocabularyStateRepository states;

    VocabularyService service;

    @BeforeEach
    void setUp() {
        service = new VocabularyService(concepts, phrases, states);
    }

    @Test
    void seedingCopiesTheCodesTermsInOrderAndIsIdempotent() {
        service.seed();
        assertThat(service.version()).isEqualTo(1);
        VocabularySnapshot s = service.snapshot();
        assertThat(s.sideEffects()).isEqualTo(Vocabulary.builtInSideEffects());
        assertThat(s.responses()).isEqualTo(Vocabulary.builtInResponses());
        assertThat(concepts.count()).isEqualTo(ConceptIds.sideEffectLabels().size() + 4);
        assertThat(concepts.findAll()).allMatch(VocabularyConcept::isSystem);
        assertThat(concepts.findById("response:partial")).hasValueSatisfying(c -> assertThat(c.getLabel()).isEqualTo("Partial"));

        assertThat(service.seed()).isFalse();                 // a restart with the same code changes nothing
        assertThat(service.version()).isEqualTo(1);
    }

    @Test
    void reseedingSwitchesOffWhatTheCodeDroppedButNeverWhatAnAdminAddedOrRevivesWhatTheySwitchedOff() {
        service.seed();
        // an administrator's phrase, and a built-in pattern they switched off
        VocabularyPhrase added = new VocabularyPhrase();
        added.setConceptId("sedation");
        added.setText("knocked out");
        added.setType(VocabularyPhrase.Type.PHRASE);
        added.setPosition(VocabularyPhrase.ADDED_POSITION_BASE + 1);
        phrases.save(added);
        VocabularyPhrase stable = phrases.findAll().stream().filter(p -> p.getText().equals("stable")).findFirst().orElseThrow();
        stable.setActive(false);
        phrases.save(stable);
        // a pattern an older release shipped and this one no longer has
        VocabularyPhrase dropped = new VocabularyPhrase();
        dropped.setConceptId("sedation");
        dropped.setText("zonked");
        dropped.setType(VocabularyPhrase.Type.PATTERN);
        dropped.setSystem(true);
        dropped.setPosition(5);
        phrases.save(dropped);

        assertThat(service.seed()).isTrue();
        assertThat(service.version()).isEqualTo(2);
        assertThat(phrases.findById(dropped.getId())).hasValueSatisfying(p -> assertThat(p.isActive()).isFalse());
        assertThat(phrases.findById(added.getId())).hasValueSatisfying(p -> assertThat(p.isActive()).isTrue());
        assertThat(phrases.findById(stable.getId())).hasValueSatisfying(p -> assertThat(p.isActive()).isFalse());

        VocabularySnapshot s = service.snapshot();
        assertThat(s.sideEffects()).last().isEqualTo(new Vocabulary.Term("Sedation", Vocabulary.phraseRegex("knocked out")));
        assertThat(s.responses()).noneMatch(t -> t.regex().equals("stable"));
        assertThat(s.sideEffects()).noneMatch(t -> t.regex().equals("zonked"));
    }
}
