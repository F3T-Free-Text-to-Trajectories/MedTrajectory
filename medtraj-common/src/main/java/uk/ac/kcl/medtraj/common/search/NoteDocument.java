package uk.ac.kcl.medtraj.common.search;

import uk.ac.kcl.medtraj.core.model.ClinicalNote;

import java.time.Instant;
import java.time.LocalDate;

/** A clinical note as stored in OpenSearch. */
public record NoteDocument(String projectId,
                           String docId,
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

    public ClinicalNote toClinicalNote() {
        return new ClinicalNote(docId, patientId, date, noteType, text);
    }
}
