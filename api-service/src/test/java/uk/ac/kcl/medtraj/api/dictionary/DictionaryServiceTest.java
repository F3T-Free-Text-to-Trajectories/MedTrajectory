package uk.ac.kcl.medtraj.api.dictionary;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.server.ResponseStatusException;
import uk.ac.kcl.medtraj.api.ontology.MedicationConcept;
import uk.ac.kcl.medtraj.api.ontology.MedicationConceptRepository;
import uk.ac.kcl.medtraj.api.project.Project;
import uk.ac.kcl.medtraj.api.project.ProjectRepository;
import uk.ac.kcl.medtraj.api.user.AppUser;
import uk.ac.kcl.medtraj.core.model.ConceptIds;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Phases 1, 2 and 4 against a database: concepts, packs, proposals, review, releases and a project's release. */
@DataJpaTest
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:dictionary;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.jpa.hibernate.ddl-auto=create-drop"})
class DictionaryServiceTest {

    @org.springframework.context.annotation.Configuration
    @org.springframework.boot.autoconfigure.EnableAutoConfiguration
    @org.springframework.boot.autoconfigure.domain.EntityScan(basePackageClasses = {DictionaryConcept.class,
            MedicationConcept.class, Project.class, AppUser.class,
            uk.ac.kcl.medtraj.api.vocabulary.VocabularyConcept.class})
    @org.springframework.data.jpa.repository.config.EnableJpaRepositories(basePackageClasses = {
            DictionaryConceptRepository.class, MedicationConceptRepository.class, ProjectRepository.class,
            uk.ac.kcl.medtraj.api.vocabulary.VocabularyConceptRepository.class})
    static class Config {
    }

    @Autowired DictionaryConceptRepository concepts;
    @Autowired CodeSystemRepository systems;
    @Autowired TerminologyCodeRepository codes;
    @Autowired ConceptMappingRepository mappings;
    @Autowired DictionaryReleaseRepository releases;
    @Autowired MedicationConceptRepository medications;
    @Autowired ProjectRepository projects;
    @Autowired JdbcTemplate jdbc;
    @Autowired uk.ac.kcl.medtraj.api.vocabulary.VocabularyConceptRepository vocabularyConcepts;
    @Autowired uk.ac.kcl.medtraj.api.vocabulary.VocabularyPhraseRepository vocabularyPhrases;
    @Autowired uk.ac.kcl.medtraj.api.vocabulary.VocabularyStateRepository vocabularyStates;

    DictionaryService service;

    static final String HPO = """
            format-version: 1.2
            data-version: hp/releases/2099-01-01

            [Term]
            id: HP:9000003
            name: Sedation

            [Term]
            id: HP:9000004
            name: Example weight increase
            synonym: "Weight gain" EXACT []

            [Term]
            id: HP:9000005
            name: Hyperprolactinemia
            """;

    @BeforeEach
    void setUp() {
        ObjectMapper json = new ObjectMapper().registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        service = new DictionaryService(concepts, systems, codes, mappings, releases, medications, projects,
                new DictionaryProperties(true, true, "https://example.org/medtrajectory"), jdbc, json, vocabulary());
        MedicationConcept olz = new MedicationConcept();
        olz.setId("olanzapine");
        olz.setName("Olanzapine");
        olz.setDrugClass("ANTIPSYCHOTIC");
        medications.save(olz);
        service.syncConcepts();
        service.ensureSystems();
    }

    @Test
    void everyMedicationSideEffectAndOutcomeHasAConcept() {
        assertThat(concepts.count()).isEqualTo(1 + ConceptIds.generated().size());
        assertThat(concepts.findById("dizziness_hypotension")).get()
                .extracting(DictionaryConcept::getLabel).isEqualTo("Dizziness / hypotension");
        assertThat(concepts.findById("after_stop:side_effect_resolved")).get()
                .extracting(DictionaryConcept::getValueSet).isEqualTo("after_stop");
        assertThat(service.syncConcepts()).as("idempotent").isZero();
    }

    @Test
    void packLoadsProposesAndOnlyReviewersApprove() throws Exception {
        DictionaryService.LoadResult r = service.loadPack("HP", null, in(HPO));
        assertThat(r.codes()).isEqualTo(3);
        assertThat(r.system().loadedRelease()).isEqualTo("hp/releases/2099-01-01");

        assertThat(service.propose("HP", "editor")).isEqualTo(3);
        List<DictionaryService.MappingDto> proposed = service.listMappings("PROPOSED", "HP");
        assertThat(proposed).extracting(m -> m.conceptId() + " " + m.predicate() + " " + m.code()).containsExactlyInAnyOrder(
                "sedation EXACT HP:9000003",               // label = label
                "weight_gain CLOSE HP:9000004",            // label = synonym
                "hyperprolactinaemia EXACT HP:9000005");   // British and American spellings
        assertThat(service.propose("HP", "editor")).as("not proposed twice").isZero();

        AppUser editor = user("editor", true, false);
        AppUser reviewer = user("clinician", false, true);
        Long sedation = proposed.stream().filter(m -> m.conceptId().equals("sedation")).findFirst().orElseThrow().id();
        assertThatThrownBy(() -> service.review(sedation, new DictionaryService.ReviewRequest(ConceptMapping.Status.APPROVED, null, null), editor))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("reviewers");
        String[] change = service.review(sedation, new DictionaryService.ReviewRequest(ConceptMapping.Status.APPROVED, null, "checked"), reviewer);
        assertThat(change[0]).endsWith("[PROPOSED]");
        assertThat(change[1]).isEqualTo("sedation skos:exactMatch HP:9000003 [APPROVED]");
    }

    @Test
    void releaseFreezesApprovedMappingsAndProjectsChooseOne() throws Exception {
        service.loadPack("HP", null, in(HPO));
        service.propose("HP", "editor");
        AppUser reviewer = user("clinician", false, true);
        for (DictionaryService.MappingDto m : service.listMappings("PROPOSED", "HP")) {
            ConceptMapping.Status decision = m.conceptId().equals("sedation") ? ConceptMapping.Status.APPROVED : ConceptMapping.Status.REJECTED;
            service.review(m.id(), new DictionaryService.ReviewRequest(decision, null, null), reviewer);
        }
        DictionaryService.ReleaseDto rel = service.createRelease(new DictionaryService.ReleaseRequest("1.0.0", "first"), "editor");
        assertThat(rel.mappings()).isEqualTo(1);
        assertThat(rel.openSystems()).containsExactly("HP");
        assertThatThrownBy(() -> service.createRelease(new DictionaryService.ReleaseRequest("0.9.0", null), "editor"))
                .hasMessageContaining("later than");

        // a mapping approved after the release does not change it
        Long weight = service.listMappings("REJECTED", "HP").stream().filter(m -> m.conceptId().equals("weight_gain"))
                .findFirst().orElseThrow().id();
        service.review(weight, new DictionaryService.ReviewRequest(ConceptMapping.Status.APPROVED, null, "on reflection"), reviewer);
        ReleaseSnapshot snap = service.snapshot("1.0.0");
        assertThat(snap.mappings()).extracting(ReleaseSnapshot.Mapping::conceptId).containsExactly("sedation");
        assertThat(snap.concepts()).allMatch(c -> "1.0.0".equals(c.addedIn()));

        Project p = new Project();
        p.setName("Test project");
        p = projects.save(p);
        assertThat(service.projectSnapshot(p.getId())).isNull();
        service.setProjectRelease(p.getId(), "1.0.0");
        assertThat(service.projectSnapshot(p.getId()).version()).isEqualTo("1.0.0");
        Long id = p.getId();
        assertThatThrownBy(() -> service.setProjectRelease(id, "9.9.9")).hasMessageContaining("Unknown");
    }

    @Test
    void manualMappingsMustUseALoadedCodeOfTheRightKind() throws Exception {
        service.loadPack("HP", null, in(HPO));
        AppUser editor = user("editor", true, false);
        assertThatThrownBy(() -> service.addMapping(new DictionaryService.MappingRequest("olanzapine", "HP", "HP:9000003",
                ConceptMapping.Predicate.EXACT, null), editor)).hasMessageContaining("side-effect");
        assertThatThrownBy(() -> service.addMapping(new DictionaryService.MappingRequest("sedation", "HP", "HP:0000000",
                ConceptMapping.Predicate.EXACT, null), editor)).hasMessageContaining("not in the loaded");
        assertThatThrownBy(() -> service.addMapping(new DictionaryService.MappingRequest("sedation", "HP", "HP:9000003",
                ConceptMapping.Predicate.EXACT, null), user("viewer", false, false))).hasMessageContaining("Only");
    }

    static AppUser user(String name, boolean admin, boolean reviewer) {
        AppUser u = new AppUser();
        u.setUsername(name);
        u.setAdmin(admin);
        u.setMappingReviewer(reviewer);
        return u;
    }

    static ByteArrayInputStream in(String s) {
        return new ByteArrayInputStream(s.getBytes(StandardCharsets.UTF_8));
    }

    private uk.ac.kcl.medtraj.api.vocabulary.VocabularyService vocabulary() {
        var v = new uk.ac.kcl.medtraj.api.vocabulary.VocabularyService(vocabularyConcepts, vocabularyPhrases, vocabularyStates);
        v.seed();
        return v;
    }
}
