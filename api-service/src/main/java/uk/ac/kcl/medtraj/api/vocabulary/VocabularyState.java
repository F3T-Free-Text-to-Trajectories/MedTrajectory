package uk.ac.kcl.medtraj.api.vocabulary;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/** One row: the vocabulary's version, raised by every change, so extraction workers know to refresh. */
@Entity
@Table(name = "vocabulary_state")
@Getter
@Setter
@NoArgsConstructor
public class VocabularyState {

    public static final long ID = 1L;

    @Id
    private Long id = ID;

    private int version;

    private Instant changedAt = Instant.now();
}
