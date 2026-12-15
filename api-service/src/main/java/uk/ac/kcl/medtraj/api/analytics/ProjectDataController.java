package uk.ac.kcl.medtraj.api.analytics;

import lombok.RequiredArgsConstructor;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import uk.ac.kcl.medtraj.api.analytics.ProjectDataRepository.DocumentDetail;
import uk.ac.kcl.medtraj.api.analytics.ProjectDataRepository.NoteSummary;
import uk.ac.kcl.medtraj.api.analytics.ProjectDataRepository.PageDto;
import uk.ac.kcl.medtraj.api.analytics.ProjectDataRepository.PatientSummary;
import uk.ac.kcl.medtraj.api.analytics.ProjectDataRepository.ProjectStats;
import uk.ac.kcl.medtraj.api.audit.AuditService;
import uk.ac.kcl.medtraj.api.ingest.ImportMode;
import uk.ac.kcl.medtraj.api.ingest.IngestService;
import uk.ac.kcl.medtraj.api.ingest.JobDto;
import uk.ac.kcl.medtraj.api.ingest.JobService;
import uk.ac.kcl.medtraj.api.project.ProjectRole;
import uk.ac.kcl.medtraj.api.security.ProjectAccessService;
import uk.ac.kcl.medtraj.api.security.ProjectAccessService.ProjectAccess;

import java.util.List;
import java.util.Locale;

/** Data upload, pipeline jobs and browsing of a project's documents and patients. */
@RestController
@RequestMapping("/api/projects/{projectId}")
@RequiredArgsConstructor
public class ProjectDataController {

    private final ProjectAccessService access;
    private final IngestService ingest;
    private final JobService jobs;
    private final ProjectDataRepository data;
    private final AuditService audit;

    @PostMapping(value = "/uploads/notes", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<JobDto> uploadNotes(@PathVariable Long projectId, @RequestPart("file") MultipartFile file,
                                              @RequestParam(defaultValue = "REPLACE") ImportMode mode) {
        ProjectAccess a = access.require(projectId, ProjectRole.ANALYST);
        JobDto job = ingest.uploadNotes(projectId, file, mode, a.user().getUsername());
        audit.record(a.user().getUsername(), projectId, "UPLOAD_NOTES",
                file.getOriginalFilename() + " " + mode + " job " + job.id());
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(job);
    }

    @PostMapping(value = "/uploads/medications", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<JobDto> uploadMedications(@PathVariable Long projectId, @RequestPart("file") MultipartFile file,
                                              @RequestParam(defaultValue = "REPLACE") ImportMode mode) {
        ProjectAccess a = access.require(projectId, ProjectRole.ANALYST);
        JobDto job = ingest.uploadMedications(projectId, file, mode, a.user().getUsername());
        audit.record(a.user().getUsername(), projectId, "UPLOAD_MEDICATIONS",
                file.getOriginalFilename() + " " + mode + " job " + job.id());
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(job);
    }

    @PostMapping("/reprocess")
    public ResponseEntity<JobDto> reprocess(@PathVariable Long projectId,
                                            @RequestParam(required = false) String only) {
        ProjectAccess a = access.require(projectId, ProjectRole.OWNER);
        // only=retry: the notes that fell back to the rules or failed
        boolean retryOnly = "retry".equalsIgnoreCase(only);
        if (only != null && !retryOnly) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "only= accepts 'retry'");
        }
        JobDto job = ingest.reprocess(projectId, a.user().getUsername(), retryOnly);
        audit.record(a.user().getUsername(), projectId, "REPROCESS", (retryOnly ? "fallback and failed notes, " : "") + "job " + job.id());
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(job);
    }

    @GetMapping("/jobs")
    public List<JobDto> jobs(@PathVariable Long projectId) {
        access.require(projectId, ProjectRole.ANALYST);
        return jobs.list(projectId);
    }

    @PostMapping("/jobs/{jobId}/pause")
    public JobDto pauseJob(@PathVariable Long projectId, @PathVariable String jobId) {
        ProjectAccess a = access.require(projectId, ProjectRole.ANALYST);
        JobDto j = ingest.pause(projectId, jobId, a.user().getUsername());
        audit.record(a.user().getUsername(), projectId, "JOB_PAUSED", "job " + jobId);
        return j;
    }

    @PostMapping("/jobs/{jobId}/resume")
    public JobDto resumeJob(@PathVariable Long projectId, @PathVariable String jobId) {
        ProjectAccess a = access.require(projectId, ProjectRole.ANALYST);
        JobDto j = ingest.resume(projectId, jobId, a.user().getUsername());
        audit.record(a.user().getUsername(), projectId, "JOB_RESUMED", "job " + jobId);
        return j;
    }

    @PostMapping("/jobs/{jobId}/cancel")
    public JobDto cancelJob(@PathVariable Long projectId, @PathVariable String jobId) {
        ProjectAccess a = access.require(projectId, ProjectRole.ANALYST);
        JobDto j = ingest.cancel(projectId, jobId, a.user().getUsername());
        audit.record(a.user().getUsername(), projectId, "JOB_CANCELLED", "job " + jobId);
        return j;
    }

    @GetMapping("/jobs/{jobId}")
    public JobDto job(@PathVariable Long projectId, @PathVariable String jobId) {
        access.require(projectId, ProjectRole.ANALYST);
        return jobs.get(projectId, jobId);
    }

    @GetMapping("/stats")
    public ProjectStats stats(@PathVariable Long projectId) {
        access.require(projectId, ProjectRole.VIEWER);
        return data.stats(String.valueOf(projectId));
    }

    /** Notes and mentions by extractor, and warnings about how the project was extracted. */
    @GetMapping("/extraction-summary")
    public ExtractionSummary extractionSummary(@PathVariable Long projectId) {
        ProjectAccess a = access.require(projectId, ProjectRole.VIEWER);
        Map<String, Map<String, Long>> c = data.countsByExtractor(String.valueOf(projectId));
        return ExtractionSummary.of(c.get("notes"), c.get("mentions"), a.project().getExtraction().getMode());
    }

    @GetMapping("/patients")
    public PageDto<PatientSummary> patients(@PathVariable Long projectId,
                                            @RequestParam(required = false) String q,
                                            @RequestParam(defaultValue = "0") int page,
                                            @RequestParam(defaultValue = "50") int size) {
        access.require(projectId, ProjectRole.ANALYST);
        int s = Math.max(1, Math.min(size, 500));
        String needle = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
        List<PatientSummary> all = data.patientSummaries(String.valueOf(projectId), null).values().stream()
                .filter(p -> needle.isEmpty() || p.patientId().toLowerCase(Locale.ROOT).contains(needle))
                .toList();
        int from = Math.min(page * s, all.size());
        int to = Math.min(from + s, all.size());
        return new PageDto<>(all.subList(from, to), all.size(), page, s);
    }

    @GetMapping("/documents")
    public PageDto<NoteSummary> documents(@PathVariable Long projectId,
                                          @RequestParam(required = false) String patientId,
                                          @RequestParam(required = false) String q,
                                          @RequestParam(required = false) String status,
                                          @RequestParam(defaultValue = "0") int page,
                                          @RequestParam(defaultValue = "25") int size) {
        access.require(projectId, ProjectRole.ANALYST);
        int s = Math.max(1, Math.min(size, 200));
        int p = Math.max(0, Math.min(page, 10_000 / s - 1));
        return data.documents(String.valueOf(projectId), patientId, q, status, p, s);
    }

    @GetMapping("/documents/{docId}")
    public DocumentDetail document(@PathVariable Long projectId, @PathVariable String docId) {
        ProjectAccess a = access.require(projectId, ProjectRole.ANALYST);
        DocumentDetail d = data.document(String.valueOf(projectId), docId);
        if (d == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Document not found");
        audit.record(a.user().getUsername(), projectId, "VIEW_DOCUMENT", docId);
        return d;
    }
}
