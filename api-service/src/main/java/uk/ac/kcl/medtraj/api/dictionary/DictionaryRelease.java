package uk.ac.kcl.medtraj.api.dictionary;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

/**
 * A frozen dictionary release: the concepts and approved mappings at the time it was cut, stored as JSON
 * ({@link ReleaseSnapshot}) so a project's mapped exports stay reproducible however the dictionary changes later.
 */
@Entity
@Table(name = "dictionary_release")
@Getter
@Setter
@NoArgsConstructor
public class DictionaryRelease {

    @Id
    @Column(length = 30)
    private String version;

    private Instant createdAt = Instant.now();

    @Column(length = 100)
    private String createdBy;

    @Column(length = 2000)
    private String notes;

    /** Set once the open release is deposited (e.g. on Zenodo). */
    @Column(length = 200)
    private String doi;

    /** Text (not a large object), so Postgres stores it as {@code text}. */
    @JdbcTypeCode(SqlTypes.LONG32VARCHAR)
    @Column(nullable = false)
    private String snapshot;
}
