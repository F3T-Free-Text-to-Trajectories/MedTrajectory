package uk.ac.kcl.medtraj.api.user;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

@Entity
@Table(name = "app_user")
@Getter
@Setter
@NoArgsConstructor
public class AppUser {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 100)
    private String username;

    @Column(length = 200)
    private String displayName;

    @Column(length = 200)
    private String email;

    @Column(nullable = false)
    private String passwordHash;

    private boolean enabled = true;

    /** Global administrators manage users, the ontology and all projects. */
    private boolean admin;

    /** Mapping reviewers (clinician-researchers) approve or reject concept-dictionary mappings. */
    @org.hibernate.annotations.ColumnDefault("false")
    @Column(nullable = false)
    private boolean mappingReviewer;

    private Instant createdAt = Instant.now();

    private Instant lastLoginAt;
}
