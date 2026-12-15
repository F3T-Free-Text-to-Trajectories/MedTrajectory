package uk.ac.kcl.medtraj.api.dictionary;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/** A proposed or reviewed link from a dictionary concept to a code in a reference terminology. */
@Entity
@Table(name = "concept_mapping", indexes = {@Index(columnList = "conceptId"), @Index(columnList = "systemId")})
@Getter
@Setter
@NoArgsConstructor
public class ConceptMapping {

    /** SKOS mapping predicates, as used in SSSOM. */
    public enum Predicate {
        EXACT("skos:exactMatch", "equivalent"),
        CLOSE("skos:closeMatch", "relatedto"),
        BROAD("skos:broadMatch", "wider"),
        NARROW("skos:narrowMatch", "narrower"),
        RELATED("skos:relatedMatch", "relatedto");

        private final String curie;
        private final String fhirR4;

        Predicate(String curie, String fhirR4) {
            this.curie = curie;
            this.fhirR4 = fhirR4;
        }

        public String curie() {
            return curie;
        }

        /**
         * The FHIR R4 ConceptMap equivalence. R4 has no code for a close match, so close and related matches are both
         * "relatedto"; the SKOS predicate is kept in the target's comment, so nothing is lost.
         */
        public String fhirR4() {
            return fhirR4;
        }
    }

    /** SEMAPV mapping justifications. */
    public enum Justification {
        LEXICAL("semapv:LexicalMatching"),
        MANUAL("semapv:ManualMappingCuration");

        private final String curie;

        Justification(String curie) {
            this.curie = curie;
        }

        public String curie() {
            return curie;
        }
    }

    public enum Status { PROPOSED, APPROVED, REJECTED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 150)
    private String conceptId;

    @Column(nullable = false, length = 30)
    private String systemId;

    @Column(nullable = false, length = 100)
    private String code;

    /** The code's label when the mapping was made. */
    @Column(length = 500)
    private String codeLabel;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Predicate predicate;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Justification justification;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Status status = Status.PROPOSED;

    /** The terminology release the code was taken from. */
    @Column(length = 100)
    private String systemRelease;

    @Column(length = 100)
    private String author;

    @Column(length = 100)
    private String reviewer;

    @Column(length = 1000)
    private String comment;

    private Instant createdAt = Instant.now();

    private Instant reviewedAt;
}
