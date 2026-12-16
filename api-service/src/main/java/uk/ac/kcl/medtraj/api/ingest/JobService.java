package uk.ac.kcl.medtraj.api.ingest;

import uk.ac.kcl.medtraj.common.search.NoteDocument;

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
    private final uk.ac.kcl.medtraj.common.search.DocumentStore store;

    @Transactional
    public IngestionJob create(Long projectId, IngestionJob.Type type, String fileName, String user) {
        return create(projectId, type, fileName, user, null);
    }

    /** @param selection for a reprocess, which notes it covers (see {@link IngestionJob#getSelection()}) */
    public IngestionJob create(Long projectId, IngestionJob.Type type, String fileName, String user, String selection) {
        IngestionJob j = new IngestionJob();
        j.setSelection(selection);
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
            if (j.getStatus() == Status.QUEUED) j.setStatus(Status.RUNNING);
            if (!j.isFinished()) j.setPhase(phase);
        });
    }

    /** The job's current status, read fresh (the upload worker checks it between batches). */
    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public Status status(String jobId) {
        return jobs.findById(jobId).map(IngestionJob::getStatus).orElse(Status.CANCELLED);
    }

    // ------------------------------------------------------------------ pause, resume, cancel

    /**
     * Pauses a running job: the upload worker stops reading after its current batch, and the job's notes still
     * waiting for extraction are marked paused, so the extraction service skips them until the job is resumed.
     */
    @Transactional
    public JobDto pause(Long projectId, String jobId, String user) {
        IngestionJob j = owned(projectId, jobId);
        if (j.getStatus() != Status.RUNNING && j.getStatus() != Status.QUEUED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Only a running job can be paused");
        }
        j.setStatus(Status.PAUSED);
        j.setMessage(append(j.getMessage(), "Paused by " + user + "."));
        return JobDto.of(j);
    }

    /** After {@link #pause}: notes already queued are held back (outside the transaction, in OpenSearch). */
    public long holdNotes(IngestionJob.Type type, Long projectId, String jobId) {
        if (type == IngestionJob.Type.MEDICATIONS) return 0;
        return store.setJobNoteStatus(String.valueOf(projectId), jobId, NoteDocument.PENDING, NoteDocument.PAUSED);
    }

    /** Resumes a paused job; the caller then puts its paused notes back in the queue. */
    @Transactional
    public JobDto resume(Long projectId, String jobId, String user) {
        IngestionJob j = owned(projectId, jobId);
        if (j.getStatus() != Status.PAUSED) throw new ResponseStatusException(HttpStatus.CONFLICT, "The job is not paused");
        j.setStatus(Status.RUNNING);
        j.setMessage(append(j.getMessage(), "Resumed by " + user + "."));
        return JobDto.of(j);
    }

    /**
     * Cancels a job: the upload worker stops reading, and the job's notes not yet extracted are marked cancelled
     * (they show as not extracted until extraction is re-run). Notes already extracted keep their results.
     */
    @Transactional
    public JobDto cancel(Long projectId, String jobId, String user) {
        IngestionJob j = owned(projectId, jobId);
        if (j.isFinished()) throw new ResponseStatusException(HttpStatus.CONFLICT, "The job has already finished");
        j.setStatus(Status.CANCELLED);
        j.setPhase(Phase.DONE);
        j.setCompletedAt(Instant.now());
        j.setMessage(append(j.getMessage(), "Cancelled by " + user + "."));
        return JobDto.of(j);
    }

    /** After {@link #cancel}: marks the job's waiting and paused notes cancelled; returns how many. */
    public long cancelNotes(IngestionJob.Type type, Long projectId, String jobId) {
        if (type == IngestionJob.Type.MEDICATIONS) return 0;
        String p = String.valueOf(projectId);
        long n = store.setJobNoteStatus(p, jobId, NoteDocument.PENDING, NoteDocument.CANCELLED)
                + store.setJobNoteStatus(p, jobId, NoteDocument.PAUSED, NoteDocument.CANCELLED);
        return n;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void note(String jobId, String text) {
        jobs.findById(jobId).ifPresent(j -> j.setMessage(append(j.getMessage(), text)));
    }

    private IngestionJob owned(Long projectId, String jobId) {
        return jobs.findById(jobId).filter(x -> x.getProjectId().equals(projectId))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    private static String append(String message, String text) {
        String m = message == null || message.isBlank() ? text : message + " " + text;
        return m.length() > 4000 ? m.substring(m.length() - 4000) : m;
    }

    /** Called when all records have been read and handed to the pipeline. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void finishSubmission(String jobId, int total, int rejected, int unmapped, String message, Phase next) {
        jobs.findById(jobId).ifPresent(j -> {
            j.setTotalRecords(total);
            j.setRejectedRows(rejected);
            j.setUnmappedRecords(unmapped);
            j.setMessage(append(j.getMessage(), message));   // keeps any "Paused by …" notes
            j.setPhase(next);
        });
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void addSubmitted(String jobId, int n) {
        if (n > 0) jobs.addSubmitted(jobId, n);
    }

    /** Applies a batch of pipeline events for one job in a single update. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void addCounts(String jobId, int processed, int failed) {
        if (processed > 0 || failed > 0) jobs.addCounts(jobId, processed, failed);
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

    /**
     * Marks the job complete when processed + failed covers every submitted record and, for notes, none of the job's
     * notes is still waiting: the counts alone can run ahead if Kafka delivers a note twice. Idempotent.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean completeIfDone(String jobId) {
        IngestionJob j = jobs.findById(jobId).orElse(null);
        if (j == null || j.isFinished() || j.getStatus() == Status.PAUSED) return false;
        // Only once every record has been read and queued: notes then move to EXTRACTING, medication records to
        // INDEXING. Until then the total is not known, so the counts say nothing about being done.
        Phase finalPhase = j.getType() == IngestionJob.Type.MEDICATIONS ? Phase.INDEXING : Phase.EXTRACTING;
        if (j.getPhase() != finalPhase) return false;
        if (j.getProcessed() + j.getFailed() < j.getTotalRecords()) return false;
        if (j.getType() != IngestionJob.Type.MEDICATIONS && j.getTotalRecords() > 0) {
            java.util.Map<String, Long> notes = store.jobNoteStatusCounts(String.valueOf(j.getProjectId()), jobId);
            long waiting = notes.getOrDefault(NoteDocument.PENDING, 0L) + notes.getOrDefault(NoteDocument.PAUSED, 0L);
            if (waiting > 0) return false;
        }
        j.setStatus(j.getFailed() > 0 || j.getRejectedRows() > 0 ? Status.COMPLETED_WITH_ERRORS : Status.COMPLETED);
        j.setPhase(Phase.DONE);
        j.setCompletedAt(Instant.now());
        projects.bumpDataVersion(j.getProjectId());
        log.info("Job {} completed: {} processed, {} failed, {} rejected", jobId, j.getProcessed(), j.getFailed(),
                j.getRejectedRows());
        return true;
    }
}
