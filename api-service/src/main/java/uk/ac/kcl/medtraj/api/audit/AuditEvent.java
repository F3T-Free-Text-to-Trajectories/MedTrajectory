package uk.ac.kcl.medtraj.api.audit;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/** Append-only record of security-relevant actions (logins, uploads, patient-level views, exports). */
@Entity
@Table(name = "audit_event", indexes = @Index(name = "idx_audit_project", columnList = "project_id"))
@Getter
@Setter
@NoArgsConstructor
public class AuditEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Instant timestamp = Instant.now();

    @Column(length = 100)
    private String username;

    @Column(name = "project_id")
    private Long projectId;

    @Column(length = 60)
    private String action;

    @Column(length = 1000)
    private String detail;
}
