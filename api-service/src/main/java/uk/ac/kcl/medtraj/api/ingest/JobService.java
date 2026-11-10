package uk.ac.kcl.medtraj.api.ingest;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import uk.ac.kcl.medtraj.api.ingest.IngestionJob.Phase;
import uk.ac.kcl.medtraj.api.ingest.IngestionJob.Status;
import uk.ac.kcl.medtraj.api.project.ProjectRepository;
import uk.ac.kcl.medtraj.common.pipeline.PipelineEvent;

import java.time.Instant;
import java.util.List;

/**
 * Job state transitions. Each method runs in its own transaction; progress counters are only
 * changed through atomic update statements so that the upload worker and the Kafka listener
 * never overwrite each other's updates (the entity uses dynamic updates).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class JobService {

    private final IngestionJobRepository jobs;
    private final ProjectRepository projects;

    @Transactional
    public IngestionJob create(Long projectId, IngestionJob.Type type, String fileName, String user) {
        IngestionJob j = new IngestionJob();
        j.setProjectId(projectId);
        j.setType(type);
        j.setFileName(fileName);
        j.setCreatedBy(user);
        return jobs.save(j);
    }

    @Transactional(readOnly = true)
    public List<JobDto> list(Long projectId) {
        return jobs.findTop50ByProjectIdOrderByCreatedAtDesc(projectId).stream().map(JobDto::of).toList();
    }

    @Transactional(readOnly = true)
    public JobDto get(Long projectId, String jobId) {
        IngestionJob j = jobs.findById(jobId).filter(x -> x.getProjectId().equals(projectId))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        return JobDto.of(j);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void startPhase(String jobId, Phase phase) {
        jobs.findById(jobId).ifPresent(j -> {
            j.setStatus(Status.RUNNING);
            j.setPhase(phase);
        });
    }

    /** Called when all records have been read and handed to the pipeline. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void finishSubmission(String jobId, int total, int rejected, int unmapped, String message, Phase next) {
        jobs.findById(jobId).ifPresent(j -> {
            j.setTotalRecords(total);
            j.setRejectedRows(rejected);
            j.setUnmappedRecords(unmapped);
            j.setMessage(message);
            j.setPhase(next);
        });
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void addProcessed(String jobId, int n) {
        if (n > 0) jobs.addProcessed(jobId, n);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void addFailed(String jobId, int n) {
        if (n > 0) jobs.addFailed(jobId, n);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void fail(String jobId, String message) {
        jobs.findById(jobId).ifPresent(j -> {
            j.setStatus(Status.FAILED);
            j.setPhase(Phase.DONE);
            j.setMessage(message);
            j.setCompletedAt(Instant.now());
        });
    }

    /** Applies a pipeline event from Kafka and completes the job when all notes are accounted for. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void onPipelineEvent(PipelineEvent event) {
        if (event.jobId() == null) return;
        if (event.status() == PipelineEvent.Status.EXTRACTED) jobs.addProcessed(event.jobId(), 1);
        else jobs.addFailed(event.jobId(), 1);
    }

    /** Marks the job complete when processed + failed covers every submitted record. Idempotent. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean completeIfDone(String jobId) {
        IngestionJob j = jobs.findById(jobId).orElse(null);
        if (j == null || j.isFinished()) return false;
        if (j.getPhase() != Phase.EXTRACTING && j.getPhase() != Phase.INDEXING) return false;
        if (j.getProcessed() + j.getFailed() < j.getTotalRecords()) return false;
        j.setStatus(j.getFailed() > 0 || j.getRejectedRows() > 0 ? Status.COMPLETED_WITH_ERRORS : Status.COMPLETED);
        j.setPhase(Phase.DONE);
        j.setCompletedAt(Instant.now());
        projects.bumpDataVersion(j.getProjectId());
        log.info("Job {} completed: {} processed, {} failed, {} rejected", jobId, j.getProcessed(), j.getFailed(),
                j.getRejectedRows());
        return true;
    }
}
