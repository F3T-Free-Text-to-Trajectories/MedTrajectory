package uk.ac.kcl.medtraj.api.project;

import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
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
import uk.ac.kcl.medtraj.api.ontology.MedicationConcept;

import java.time.Instant;
import java.util.HashSet;
import java.util.Set;

/**
 * A research project: an isolated dataset in OpenSearch (every document carries the project
 * id), a medication scope selected from the ontology, analytic settings and members.
 */
@Entity
@Table(name = "project")
@Getter
@Setter
@NoArgsConstructor
public class Project {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 200)
    private String name;

    @Column(length = 2000)
    private String description;

    private Instant createdAt = Instant.now();

    @Column(length = 100)
    private String createdBy;

    /** Incremented whenever the medication scope changes, so workers refresh cached scopes. */
    private int scopeVersion = 1;

    /** Incremented whenever data, scope or settings change; used to invalidate cached analytics. */
    private long dataVersion = 0;

    @ManyToMany
    @JoinTable(name = "project_scope",
            joinColumns = @JoinColumn(name = "project_id"),
            inverseJoinColumns = @JoinColumn(name = "concept_id"))
    private Set<MedicationConcept> scope = new HashSet<>();

    @Embedded
    private AnalyticsSettings settings = new AnalyticsSettings();

    @Embedded
    private ExtractionSettings extraction = new ExtractionSettings();

    /** The concept-dictionary release this project's mapped and FHIR exports use (null: none chosen). */
    @Column(length = 30)
    private String dictionaryVersion;

    /** Hibernate leaves an embedded value null when all its columns are null (every field at the default). */
    public ExtractionSettings getExtraction() {
        if (extraction == null) extraction = new ExtractionSettings();
        return extraction;
    }

    public String key() {
        return String.valueOf(id);
    }

    public void touchData() {
        dataVersion++;
    }
}
