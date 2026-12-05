package uk.ac.kcl.medtraj.common.search;

import uk.ac.kcl.medtraj.core.model.ClinicalNote;

import java.time.Instant;
import java.time.LocalDate;

/** A clinical note as stored in OpenSearch. */
public record NoteDocument(String projectId,
                           /* storage key, unique across projects: "<projectId>:<sourceId>" */
                           String docId,
                           /* the note's identifier in the source system (CSV note_id or database column) */
                           String sourceId,
                           String patientId,
                           LocalDate date,
                           String noteType,
                           String text,
                           String jobId,
                           String extractionStatus,
                           String extractor,
                           Integer mentionCount,
                           String error,
                           Instant uploadedAt,
                           Instant extractedAt) {

    public static final String PENDING = "PENDING";
    public static final String DONE = "DONE";
    public static final String FAILED = "FAILED";
    /** Not extracted because its job was paused; resuming the job puts it back in the queue. */
    public static final String PAUSED = "PAUSED";
    /** Not extracted because its job was cancelled; re-run extraction to process it. */
    public static final String CANCELLED = "CANCELLED";

    /** Storage key for a source identifier within a project. */
    public static String key(String projectId, String sourceId) {
        return projectId + ":" + sourceId;
    }

    public ClinicalNote toClinicalNote() {
        return new ClinicalNote(docId, patientId, date, noteType, text);
    }
}
