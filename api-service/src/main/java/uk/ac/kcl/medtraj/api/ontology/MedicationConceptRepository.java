package uk.ac.kcl.medtraj.api.ontology;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface MedicationConceptRepository extends JpaRepository<MedicationConcept, String> {

    List<MedicationConcept> findAllByOrderByDrugClassAscNameAsc();

    List<MedicationConcept> findByActiveTrue();
}
