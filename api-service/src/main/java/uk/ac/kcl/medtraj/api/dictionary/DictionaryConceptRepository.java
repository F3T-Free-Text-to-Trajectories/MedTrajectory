package uk.ac.kcl.medtraj.api.dictionary;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface DictionaryConceptRepository extends JpaRepository<DictionaryConcept, String> {

    List<DictionaryConcept> findAllByOrderByKindAscIdAsc();

    List<DictionaryConcept> findByKind(DictionaryConcept.Kind kind);
}
