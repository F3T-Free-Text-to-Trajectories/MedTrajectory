package uk.ac.kcl.medtraj.api.ingest;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import uk.ac.kcl.medtraj.api.project.ProjectService;

import java.io.IOException;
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

    public JobDto uploadNotes(Long projectId, MultipartFile file, String user) {
        Path tmp = stage(file);
        return startNotes(projectId, tmp, file.getOriginalFilename(), user);
    }

    public JobDto uploadMedications(Long projectId, MultipartFile file, String user) {
        Path tmp = stage(file);
        return startMedications(projectId, tmp, file.getOriginalFilename(), user);
    }

    public JobDto startNotes(Long projectId, InputStream in, String fileName, String user) throws IOException {
        Path tmp = Files.createTempFile("medtraj-notes-", ".csv");
        Files.copy(in, tmp, StandardCopyOption.REPLACE_EXISTING);
        return startNotes(projectId, tmp, fileName, user);
    }

    public JobDto startMedications(Long projectId, InputStream in, String fileName, String user) throws IOException {
        Path tmp = Files.createTempFile("medtraj-meds-", ".csv");
        Files.copy(in, tmp, StandardCopyOption.REPLACE_EXISTING);
        return startMedications(projectId, tmp, fileName, user);
    }

    private JobDto startNotes(Long projectId, Path file, String fileName, String user) {
        IngestionJob job = jobs.create(projectId, IngestionJob.Type.NOTES, fileName, user);
        worker.processNotes(job.getId(), file, projectId, projects.scopeVersion(projectId));
        return JobDto.of(job);
    }

    private JobDto startMedications(Long projectId, Path file, String fileName, String user) {
        IngestionJob job = jobs.create(projectId, IngestionJob.Type.MEDICATIONS, fileName, user);
        worker.processMedications(job.getId(), file, projectId);
        return JobDto.of(job);
    }

    public JobDto reprocess(Long projectId, String user) {
        IngestionJob job = jobs.create(projectId, IngestionJob.Type.REPROCESS, null, user);
        worker.reprocess(job.getId(), projectId, projects.scopeVersion(projectId));
        return JobDto.of(job);
    }

    private static Path stage(MultipartFile file) {
        if (file == null || file.isEmpty()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Empty file");
        try {
            Path tmp = Files.createTempFile("medtraj-upload-", ".csv");
            try (InputStream in = file.getInputStream()) {
                Files.copy(in, tmp, StandardCopyOption.REPLACE_EXISTING);
            }
            return tmp;
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Could not store upload", e);
        }
    }
}
