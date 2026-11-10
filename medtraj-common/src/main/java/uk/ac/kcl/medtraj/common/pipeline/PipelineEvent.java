package uk.ac.kcl.medtraj.common.pipeline;

import java.time.Instant;

/** Outcome of processing one note, used to track job progress. */
public record PipelineEvent(String jobId,
                            String projectId,
                            String docId,
                            Status status,
                            int mentions,
                            String extractor,
                            String error,
                            Instant timestamp) {

    public enum Status { EXTRACTED, FAILED }
}
