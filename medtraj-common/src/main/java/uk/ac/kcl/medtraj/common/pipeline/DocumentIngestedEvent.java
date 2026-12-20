package uk.ac.kcl.medtraj.common.pipeline;

/**
 * Asks the extraction service to process one note.
 *
 * @param scopeVersion version of the project's medication scope when the job was created;
 *                     workers refresh their cached scope when they see a newer version
 * @param vocabularyVersion version of the deployment's side-effect and response vocabulary when the note was queued;
 *                     workers refresh their cached vocabulary when they see a newer one (0 in messages queued before
 *                     the vocabulary existed: any cached vocabulary will do)
 */
public record DocumentIngestedEvent(String jobId, String projectId, String docId, int scopeVersion, int vocabularyVersion) {

    public DocumentIngestedEvent(String jobId, String projectId, String docId, int scopeVersion) {
        this(jobId, projectId, docId, scopeVersion, 0);
    }
}
