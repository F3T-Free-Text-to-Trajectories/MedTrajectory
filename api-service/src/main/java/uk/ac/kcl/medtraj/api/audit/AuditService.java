package uk.ac.kcl.medtraj.api.audit;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
@RequiredArgsConstructor
public class AuditService {

    private final AuditEventRepository repository;

    /** Records an audit event in its own transaction so it survives failures of the caller. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(String username, Long projectId, String action, String detail) {
        AuditEvent e = new AuditEvent();
        e.setUsername(username);
        e.setProjectId(projectId);
        e.setAction(action);
        e.setDetail(detail == null ? null : detail.length() > 1000 ? detail.substring(0, 1000) : detail);
        repository.save(e);
        log.debug("audit {} {} {} {}", username, projectId, action, detail);
    }
}
