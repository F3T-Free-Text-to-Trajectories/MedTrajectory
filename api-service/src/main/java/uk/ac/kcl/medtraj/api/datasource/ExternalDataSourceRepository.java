package uk.ac.kcl.medtraj.api.datasource;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface ExternalDataSourceRepository extends JpaRepository<ExternalDataSource, Long> {

    List<ExternalDataSource> findAllByOrderByNameAsc();

    boolean existsByNameIgnoreCase(String name);

    @Query("select d from ExternalDataSource d join d.projects p where p.id = :projectId and d.enabled = true order by d.name")
    List<ExternalDataSource> findEnabledForProject(@Param("projectId") Long projectId);

    @Query("select d from ExternalDataSource d join d.projects p where p.id = :projectId")
    List<ExternalDataSource> findAllGrantedTo(@Param("projectId") Long projectId);

    @Query("select count(d) > 0 from ExternalDataSource d join d.projects p where d.id = :id and p.id = :projectId")
    boolean isGrantedTo(@Param("id") Long id, @Param("projectId") Long projectId);
}
