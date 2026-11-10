package uk.ac.kcl.medtraj.api.ontology;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import uk.ac.kcl.medtraj.core.model.OntologyConcept;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** A medication concept in the shared, administrator-managed medication ontology. */
@Entity
@Table(name = "medication_concept")
@Getter
@Setter
@NoArgsConstructor
public class MedicationConcept {

    /** Stable slug, e.g. "olanzapine". */
    @Id
    @Column(length = 100)
    private String id;

    @Column(nullable = false, length = 200)
    private String name;

    @Column(nullable = false, length = 50)
    private String drugClass;

    @Column(length = 100)
    private String subClass;

    @Column(length = 20)
    private String atcCode;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "concept_synonym", joinColumns = @JoinColumn(name = "concept_id"))
    @Column(name = "synonym", length = 200)
    private List<String> synonyms = new ArrayList<>();

    private boolean active = true;

    private Instant updatedAt = Instant.now();

    public OntologyConcept toCore() {
        return new OntologyConcept(id, name, drugClass, subClass, atcCode, List.copyOf(synonyms));
    }
}
