package uk.ac.kcl.medtraj.api.vocabulary;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface VocabularyConceptRepository extends JpaRepository<VocabularyConcept, String> {

    List<VocabularyConcept> findAllByOrderByKindAscIdAsc();
}
