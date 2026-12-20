package uk.ac.kcl.medtraj.api.vocabulary;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/**
 * A side effect or treatment-response category the extractors detect (docs/EDITABLE-CONCEPTS.md). The id is its
 * concept-dictionary id: the side-effect slug ("weight_gain") or "response:partial". System concepts are the ones
 * MedTrajectory ships with: seeded from the code at start-up and never deleted.
 */
@Entity
@Table(name = "vocabulary_concept")
@Getter
@Setter
@NoArgsConstructor
public class VocabularyConcept {

    public enum Kind { SIDE_EFFECT, RESPONSE }

    @Id
    @Column(length = 150)
    private String id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Kind kind;

    /** For a side effect, the name stored on each mention; for a response, the category's display label. */
    @Column(nullable = false, length = 300)
    private String label;

    @Column(length = 2000)
    private String definition;

    @Column(nullable = false)
    private boolean system;

    @Column(nullable = false)
    private boolean active = true;

    /** RESPONSE only: the built-in category an added category behaves as. Unused until such categories are allowed. */
    @Column(length = 30)
    private String behavesAs;

    @Column(length = 100)
    private String createdBy;

    private Instant updatedAt = Instant.now();

    /** The value the extractors give a match: the side-effect label, or the response category (PARTIAL). */
    public String matchValue() {
        return kind == Kind.RESPONSE ? id.substring(id.indexOf(':') + 1).toUpperCase(java.util.Locale.ROOT) : label;
    }
}
