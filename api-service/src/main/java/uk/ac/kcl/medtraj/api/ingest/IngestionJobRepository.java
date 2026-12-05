package uk.ac.kcl.medtraj.api.ingest;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface IngestionJobRepository extends JpaRepository<IngestionJob, String> {

    List<IngestionJob> findTop50ByProjectIdOrderByCreatedAtDesc(Long projectId);

    List<IngestionJob> findByStatusAndPhaseIn(IngestionJob.Status status, java.util.Collection<IngestionJob.Phase> phases);

    List<IngestionJob> findByProjectIdAndTypeInAndStatusInAndCreatedAtAfter(
            Long projectId, java.util.Collection<IngestionJob.Type> types,
            java.util.Collection<IngestionJob.Status> statuses, java.time.Instant after);

    @Modifying
    @Query("update IngestionJob j set j.submitted = j.submitted + :n where j.id = :id")
    int addSubmitted(@Param("id") String id, @Param("n") int n);

    @Modifying
    @Query("update IngestionJob j set j.processed = j.processed + :n, j.failed = j.failed + :f where j.id = :id")
    int addCounts(@Param("id") String id, @Param("n") int processed, @Param("f") int failed);

    @Modifying
    @Query("update IngestionJob j set j.processed = j.processed + :n where j.id = :id")
    int addProcessed(@Param("id") String id, @Param("n") int n);

    @Modifying
    @Query("update IngestionJob j set j.failed = j.failed + :n where j.id = :id")
    int addFailed(@Param("id") String id, @Param("n") int n);

    @Modifying
    @Query("delete from IngestionJob j where j.projectId = :projectId")
    int deleteAllForProject(@Param("projectId") Long projectId);
}
