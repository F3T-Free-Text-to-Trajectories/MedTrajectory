package uk.ac.kcl.medtraj.common.pipeline;

/**
 * Asks the extraction service to process one note.
 *
 * @param scopeVersion version of the project's medication scope when the job was created;
 *                     workers refresh their cached scope when they see a newer version
 */
public record DocumentIngestedEvent(String jobId, String projectId, String docId, int scopeVersion) {
}
