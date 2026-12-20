package uk.ac.kcl.medtraj.api.vocabulary;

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
import uk.ac.kcl.medtraj.core.nlp.Vocabulary;

import java.time.Instant;

/**
 * One way a vocabulary concept is written in notes. A built-in PATTERN is a regular expression from the code
 * (read-only; it can be switched off); a PHRASE is plain text an administrator adds.
 */
@Entity
@Table(name = "vocabulary_phrase", indexes = @Index(name = "idx_vocabulary_phrase_concept", columnList = "conceptId"))
@Getter
@Setter
@NoArgsConstructor
public class VocabularyPhrase {

    public enum Type { PATTERN, PHRASE }

    /** System patterns take their position in the code; administrators' phrases come after every one of them. */
    public static final int ADDED_POSITION_BASE = 1_000_000;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 150)
    private String conceptId;

    @Column(nullable = false, length = 1000)
    private String text;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private Type type;

    @Column(nullable = false)
    private boolean system;

    @Column(nullable = false)
    private boolean active = true;

    /** Matching order: on equal-length overlaps the earlier phrase wins, as in the code's lexicons. */
    @Column(nullable = false)
    private int position;

    @Column(length = 100)
    private String createdBy;

    private Instant createdAt = Instant.now();

    /** The regular expression the extractors match. */
    public String regex() {
        return type == Type.PATTERN ? text : Vocabulary.phraseRegex(text);
    }
}
