package uk.ac.kcl.medtraj.api.ingest;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.DynamicUpdate;

import java.time.Instant;
import java.util.UUID;

/**
 * Tracks one upload or re-processing run through the pipeline. Progress counters are
 * updated from Kafka pipeline events emitted by the extraction workers.
 */
@Entity
@DynamicUpdate
@Table(name = "ingestion_job", indexes = @Index(name = "idx_job_project", columnList = "project_id"))
@Getter
@Setter
@NoArgsConstructor
public class IngestionJob {

    public enum Type { NOTES, MEDICATIONS, REPROCESS }

    public enum Status { QUEUED, RUNNING, PAUSED, COMPLETED, COMPLETED_WITH_ERRORS, FAILED, CANCELLED }

    /** QUEUEING: a re-run putting the project's notes back in the queue. */
    public enum Phase { UPLOADED, PARSING, QUEUEING, INDEXING, EXTRACTING, DONE }

    @Id
    @Column(length = 36)
    private String id = UUID.randomUUID().toString();

    @Column(name = "project_id", nullable = false)
    private Long projectId;

    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private Type type;

    @Enumerated(EnumType.STRING)
    @Column(length = 30)
    private Status status = Status.QUEUED;

    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private Phase phase = Phase.UPLOADED;

    @Column(length = 300)
    private String fileName;

    /** For a reprocess: which notes it re-extracts. Null: all of the project's notes. */
    @Column(length = 20)
    private String selection;

    /** {@link #selection}: the notes read by a fallback or whose extraction failed. */
    public static final String RETRY = "RETRY";

    /** Records accepted for processing. */
    private int totalRecords;

    /** Records successfully processed (notes extracted / medication records indexed). */
    /** Records handed to the pipeline so far (the total is only known once the whole file has been read). */
    @Column(nullable = false)
    @org.hibernate.annotations.ColumnDefault("0")
    private int submitted;

    private int processed;

    /** Records that failed during processing. */
    private int failed;

    /** Rows rejected during validation (missing patient id, unparseable date, ...). */
    private int rejectedRows;

    /** Structured medication records that could not be mapped to the ontology. */
    private int unmappedRecords;

    @Column(length = 4000)
    private String message;

    @Column(length = 100)
    private String createdBy;

    private Instant createdAt = Instant.now();

    private Instant completedAt;

    public boolean isFinished() {
        return status == Status.COMPLETED || status == Status.COMPLETED_WITH_ERRORS || status == Status.FAILED
                || status == Status.CANCELLED;
    }
}
