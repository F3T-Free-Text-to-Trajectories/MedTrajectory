package uk.ac.kcl.medtraj.api.audit;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface AuditEventRepository extends JpaRepository<AuditEvent, Long> {

    List<AuditEvent> findTop200ByProjectIdOrderByTimestampDesc(Long projectId);

    List<AuditEvent> findTop200ByOrderByTimestampDesc();
}
