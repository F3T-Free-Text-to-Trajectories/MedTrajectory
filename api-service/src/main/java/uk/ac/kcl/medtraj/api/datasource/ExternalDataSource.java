package uk.ac.kcl.medtraj.api.datasource;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import uk.ac.kcl.medtraj.api.project.Project;

import java.time.Instant;
import java.util.HashSet;
import java.util.Set;

/**
 * A database that projects may import from (for example a research SQL Server). Registered by
 * administrators; the password is stored encrypted and never returned by the API. Each
 * connection is only usable from the projects it is explicitly granted to.
 */
@Entity
@Table(name = "data_source")
@Getter
@Setter
@NoArgsConstructor
public class ExternalDataSource {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 200)
    private String name;

    @Column(length = 1000)
    private String description;

    @Column(nullable = false, length = 1000)
    private String jdbcUrl;

    @Column(length = 200)
    private String username;

    /** AES-GCM encrypted password (base64), or null. */
    @Column(length = 2000)
    private String passwordEncrypted;

    private boolean enabled = true;

    @ManyToMany
    @JoinTable(name = "data_source_project",
            joinColumns = @JoinColumn(name = "data_source_id"),
            inverseJoinColumns = @JoinColumn(name = "project_id"))
    private Set<Project> projects = new HashSet<>();

    @Column(length = 100)
    private String createdBy;

    private Instant createdAt = Instant.now();

    private Instant updatedAt = Instant.now();
}
