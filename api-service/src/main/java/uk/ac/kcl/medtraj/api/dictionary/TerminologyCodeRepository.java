package uk.ac.kcl.medtraj.api.dictionary;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;

public interface TerminologyCodeRepository extends JpaRepository<TerminologyCode, Long> {

    Optional<TerminologyCode> findBySystemIdAndCode(String systemId, String code);

    List<TerminologyCode> findBySystemId(String systemId);

    @Query("select c from TerminologyCode c where c.systemId = :system and (lower(c.label) like :q or lower(c.code) like :q) "
            + "order by length(c.label), c.label")
    List<TerminologyCode> search(String system, String q, Pageable page);

    @Modifying
    @Query("delete from TerminologyCode c where c.systemId = :system")
    int deleteBySystem(String system);
}
