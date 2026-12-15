package uk.ac.kcl.medtraj.api.dictionary;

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
 * A concept in the dictionary: a medication (mirroring {@code medication_concept}), a side effect or an outcome value.
 * Generated from the code and the medication ontology; an ID is never renamed or reused, only deprecated.
 */
@Entity
@Table(name = "concept")
@Getter
@Setter
@NoArgsConstructor
public class DictionaryConcept {

    public enum Kind { MEDICATION, SIDE_EFFECT, OUTCOME }

    public enum Status { ACTIVE, DEPRECATED }

    @Id
    @Column(length = 150)
    private String id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Kind kind;

    @Column(nullable = false, length = 300)
    private String label;

    @Column(length = 2000)
    private String definition;

    /** For an outcome: its value set ("response", "stop_reason", "after_stop"). */
    @Column(length = 50)
    private String valueSet;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Status status = Status.ACTIVE;

    @Column(length = 150)
    private String replacedBy;

    /** The first dictionary release that included it (null until released). */
    @Column(length = 30)
    private String addedIn;

    private Instant createdAt = Instant.now();
}
