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

/** A reference terminology that concepts can be mapped to, and the release of it loaded at this site. */
@Entity
@Table(name = "code_system")
@Getter
@Setter
@NoArgsConstructor
public class CodeSystemEntry {

    /** Short ID, also the SSSOM/CURIE prefix: HP, MONDO, CHEBI, DMD. */
    @Id
    @Column(length = 30)
    private String id;

    @Column(nullable = false, length = 200)
    private String name;

    /** The system URI used in FHIR codings. */
    @Column(nullable = false, length = 300)
    private String fhirSystem;

    /** IRI prefix for SSSOM: the code is appended to it. */
    @Column(nullable = false, length = 300)
    private String iriPrefix;

    /** The kind of concept it is mapped to. */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private DictionaryConcept.Kind appliesTo;

    @Column(nullable = false, length = 1000)
    private String licence;

    /** Whether its mappings may be published in an open release. */
    private boolean open;

    /** The release loaded from the site's own download (null until a pack is loaded). */
    @Column(length = 100)
    private String loadedRelease;

    private Instant loadedAt;

    private int codeCount;
}
