package uk.ac.kcl.medtraj.api.dictionary;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ConceptMappingRepository extends JpaRepository<ConceptMapping, Long> {

    List<ConceptMapping> findAllByOrderByConceptIdAscSystemIdAscCodeAsc();

    List<ConceptMapping> findByStatus(ConceptMapping.Status status);

    List<ConceptMapping> findBySystemId(String systemId);

    boolean existsByConceptIdAndSystemIdAndCode(String conceptId, String systemId, String code);

    boolean existsByConceptId(String conceptId);
}
