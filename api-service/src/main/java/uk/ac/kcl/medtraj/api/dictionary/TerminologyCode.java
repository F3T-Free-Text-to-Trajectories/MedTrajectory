package uk.ac.kcl.medtraj.api.dictionary;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** One code of a loaded terminology: enough to find, show and browse it (the full ontology stays in the download). */
@Entity
@Table(name = "terminology_code",
        uniqueConstraints = @UniqueConstraint(columnNames = {"systemId", "code"}),
        indexes = @Index(columnList = "systemId"))
@Getter
@Setter
@NoArgsConstructor
public class TerminologyCode {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 30)
    private String systemId;

    /** The code as written in the system, e.g. "HP:0002360", "MONDO:0005148", "776935008". */
    @Column(nullable = false, length = 100)
    private String code;

    @Column(nullable = false, length = 500)
    private String label;

    /** Exact and related synonyms, separated by "|". */
    @Column(length = 4000)
    private String synonyms;

    /** Parent codes, separated by "|". */
    @Column(length = 1000)
    private String parents;
}
