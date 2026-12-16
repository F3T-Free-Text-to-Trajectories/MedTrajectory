package uk.ac.kcl.medtraj.api.ingest;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import uk.ac.kcl.medtraj.api.datasource.DataSourceService;
import uk.ac.kcl.medtraj.api.datasource.ExternalDataSource;
import uk.ac.kcl.medtraj.api.datasource.JdbcPolicy;
import uk.ac.kcl.medtraj.api.project.ProjectService;
import uk.ac.kcl.medtraj.common.search.DocumentStore;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** Accepts uploads, creates jobs and hands the work to the asynchronous {@link IngestWorker}. */
@Service
@RequiredArgsConstructor
public class IngestService {

    private final JobService jobs;
    private final IngestWorker worker;
    private final ProjectService projects;
    private final DataSourceService dataSources;
    private final uk.ac.kcl.medtraj.api.config.ApiProperties props;
    private final IngestionJobRepository jobRepository;
    private final DocumentStore store;

    /** Unfinished jobs older than this are treated as abandoned (e.g. interrupted by a restart). */
    static final Duration STALE_AFTER = Duration.ofHours(48);

    public JobDto uploadNotes(Long projectId, MultipartFile file, ImportMode mode, String user) {
        requireNoRunningImport(projectId, IngestionJob.Type.NOTES);
        Path tmp = stage(file);
        return startNotes(projectId, tmp, file.getOriginalFilename(), mode, user);
    }

    public JobDto uploadMedications(Long projectId, MultipartFile file, ImportMode mode, String user) {
        requireNoRunningImport(projectId, IngestionJob.Type.MEDICATIONS);
        Path tmp = stage(file);
        return startMedications(projectId, tmp, file.getOriginalFilename(), mode, user);
    }

    public JobDto startNotes(Long projectId, InputStream in, String fileName, String user) throws IOException {
        Path tmp = Files.createTempFile("medtraj-notes-", ".csv");
        Files.copy(in, tmp, StandardCopyOption.REPLACE_EXISTING);
        return startNotes(projectId, tmp, fileName, ImportMode.REPLACE, user);
    }

    public JobDto startMedications(Long projectId, InputStream in, String fileName, String user) throws IOException {
        Path tmp = Files.createTempFile("medtraj-meds-", ".csv");
        Files.copy(in, tmp, StandardCopyOption.REPLACE_EXISTING);
        return startMedications(projectId, tmp, fileName, ImportMode.REPLACE, user);
    }

    private JobDto startNotes(Long projectId, Path file, String fileName, ImportMode mode, String user) {
        IngestionJob job = jobs.create(projectId, IngestionJob.Type.NOTES, label(fileName, mode), user);
        worker.processNotes(job.getId(), file, projectId, projects.scopeVersion(projectId), mode);
        return JobDto.of(job);
    }

    private JobDto startMedications(Long projectId, Path file, String fileName, ImportMode mode, String user) {
        IngestionJob job = jobs.create(projectId, IngestionJob.Type.MEDICATIONS, label(fileName, mode), user);
        worker.processMedications(job.getId(), file, projectId, mode);
        return JobDto.of(job);
    }

    private static String label(String source, ImportMode mode) {
        return (source == null ? "upload" : source) + (mode == ImportMode.APPEND ? " (append)" : " (replace)");
    }

    /**
     * Only one import of each kind may run in a project at a time: a replacing import deletes rows that a concurrent
     * import (or, for notes, a re-extraction) is still working on.
     */
    void requireNoRunningImport(Long projectId, IngestionJob.Type type) {
        List<IngestionJob.Type> conflicting = type == IngestionJob.Type.NOTES
                ? List.of(IngestionJob.Type.NOTES, IngestionJob.Type.REPROCESS) : List.of(type);
        List<IngestionJob> running = jobRepository.findByProjectIdAndTypeInAndStatusInAndCreatedAtAfter(projectId,
                conflicting, List.of(IngestionJob.Status.QUEUED, IngestionJob.Status.RUNNING, IngestionJob.Status.PAUSED),
                Instant.now().minus(STALE_AFTER));
        if (!running.isEmpty()) {
            IngestionJob j = running.get(0);
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Another " + j.getType().name().toLowerCase()
                    + " job (" + (j.getFileName() == null ? j.getId() : j.getFileName())
                    + ") is still " + (j.getStatus() == IngestionJob.Status.PAUSED ? "paused" : "running")
                    + " in this project. Wait for it to finish, or cancel it, then import again.");
        }
    }

    /** Starts an import of notes or medication records from a SQL query on a registered connection. */
    public JobDto importFromDatabase(Long projectId, Long dataSourceId, DataSourceService.Kind kind, String sql,
                                     ImportMode mode, String user) {
        ExternalDataSource ds = dataSources.requireForProject(dataSourceId, projectId);
        String query = JdbcPolicy.checkQuery(sql);
        String label = label("SQL import from '" + ds.getName() + "'", mode);
        if (kind == DataSourceService.Kind.NOTES) {
            requireNoRunningImport(projectId, IngestionJob.Type.NOTES);
            IngestionJob job = jobs.create(projectId, IngestionJob.Type.NOTES, label, user);
            worker.importNotes(job.getId(), dataSourceId, query, projectId, projects.scopeVersion(projectId), mode);
            return JobDto.of(job);
        }
        requireNoRunningImport(projectId, IngestionJob.Type.MEDICATIONS);
        IngestionJob job = jobs.create(projectId, IngestionJob.Type.MEDICATIONS, label, user);
        worker.importMedications(job.getId(), dataSourceId, query, projectId, mode);
        return JobDto.of(job);
    }

    /** Pauses a job: reading stops after the current batch and its waiting notes are held back. */
    public JobDto pause(Long projectId, String jobId, String user) {
        JobDto j = jobs.pause(projectId, jobId, user);
        long held = jobs.holdNotes(j.type(), projectId, jobId);
        if (held > 0) jobs.note(jobId, held + " note(s) held back.");
        return jobs.get(projectId, jobId);
    }

    /** Resumes a paused job: reading carries on and its held-back notes go back in the queue. */
    public JobDto resume(Long projectId, String jobId, String user) {
        JobDto j = jobs.resume(projectId, jobId, user);
        if (j.type() != IngestionJob.Type.MEDICATIONS) worker.requeuePaused(jobId, projectId, projects.scopeVersion(projectId));
        return j;
    }

    /** Cancels a job: reading stops and its notes not yet extracted are marked cancelled. */
    public JobDto cancel(Long projectId, String jobId, String user) {
        JobDto j = jobs.cancel(projectId, jobId, user);
        long n = jobs.cancelNotes(j.type(), projectId, jobId);
        if (n > 0) jobs.note(jobId, n + " note(s) not extracted; re-run extraction to process them.");
        return jobs.get(projectId, jobId);
    }

    public JobDto reprocess(Long projectId, String user) {
        return reprocess(projectId, user, false);
    }

    /** Re-extracts all notes, or with {@code retryOnly} only the notes a fallback read or whose extraction failed. */
    public JobDto reprocess(Long projectId, String user, boolean retryOnly) {
        requireNoRunningImport(projectId, IngestionJob.Type.NOTES);
        if (retryOnly && store.countNotes(DocumentStore.notesToRetry(String.valueOf(projectId))) == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "No notes fell back to the rules or failed");
        }
        IngestionJob job = jobs.create(projectId, IngestionJob.Type.REPROCESS, null, user, retryOnly ? IngestionJob.RETRY : null);
        worker.reprocess(job.getId(), projectId, projects.scopeVersion(projectId), retryOnly);
        return JobDto.of(job);
    }

    private Path stage(MultipartFile file) {
        if (file == null || file.isEmpty()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Empty file");
        Path tmp = null;
        try {
            tmp = Files.createTempFile("medtraj-upload-", ".csv");
            try (InputStream in = file.getInputStream()) {
                UploadFiles.stage(in, tmp, props.getIngest().getMaxUnpackedMb() * 1024L * 1024L);
            }
            return tmp;
        } catch (UploadFiles.BadUpload e) {
            deleteQuietly(tmp);
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        } catch (java.util.zip.ZipException | java.io.EOFException e) {
            deleteQuietly(tmp);
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The compressed file is damaged or incomplete: " + e.getMessage());
        } catch (IOException e) {
            deleteQuietly(tmp);
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Could not store upload", e);
        }
    }

    private static void deleteQuietly(Path p) {
        if (p == null) return;
        try {
            Files.deleteIfExists(p);
        } catch (IOException ignored) {
            // a leftover temp file is harmless
        }
    }
}
