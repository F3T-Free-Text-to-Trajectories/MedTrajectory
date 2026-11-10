package uk.ac.kcl.medtraj.api.project;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import uk.ac.kcl.medtraj.api.ontology.MedicationConcept;

import java.util.List;

public interface ProjectRepository extends JpaRepository<Project, Long> {

    List<Project> findAllByOrderByNameAsc();

    boolean existsByNameIgnoreCase(String name);

    @Modifying
    @Query("update Project p set p.dataVersion = p.dataVersion + 1 where p.id = :id")
    int bumpDataVersion(@Param("id") Long id);

    @Query("select c from Project p join p.scope c where p.id = :id order by c.drugClass, c.name")
    List<MedicationConcept> findScope(@Param("id") Long id);

    @Query("select count(c) from Project p join p.scope c where p.id = :id")
    long countScope(@Param("id") Long id);
}
