package uk.ac.kcl.medtraj.api.ingest;

import java.time.Instant;

public record JobDto(String id,
                     Long projectId,
                     IngestionJob.Type type,
                     IngestionJob.Status status,
                     IngestionJob.Phase phase,
                     String fileName,
                     int totalRecords,
                     int submitted,
                     int processed,
                     int failed,
                     int rejectedRows,
                     int unmappedRecords,
                     String message,
                     String createdBy,
                     Instant createdAt,
                     Instant completedAt,
                     String selection) {

    public static JobDto of(IngestionJob j) {
        return new JobDto(j.getId(), j.getProjectId(), j.getType(), j.getStatus(), j.getPhase(), j.getFileName(),
                j.getTotalRecords(), j.getSubmitted(), j.getProcessed(), j.getFailed(), j.getRejectedRows(), j.getUnmappedRecords(),
                j.getMessage(), j.getCreatedBy(), j.getCreatedAt(), j.getCompletedAt(), j.getSelection());
    }
}
