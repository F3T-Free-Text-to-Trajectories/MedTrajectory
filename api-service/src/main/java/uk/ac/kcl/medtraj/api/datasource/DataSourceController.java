package uk.ac.kcl.medtraj.api.datasource;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import uk.ac.kcl.medtraj.api.audit.AuditService;
import uk.ac.kcl.medtraj.api.datasource.DataSourceService.ConnectionTest;
import uk.ac.kcl.medtraj.api.datasource.DataSourceService.DataSourceDto;
import uk.ac.kcl.medtraj.api.datasource.DataSourceService.DataSourceRequest;
import uk.ac.kcl.medtraj.api.datasource.DataSourceService.DataSourceSummary;
import uk.ac.kcl.medtraj.api.datasource.DataSourceService.Kind;
import uk.ac.kcl.medtraj.api.datasource.DataSourceService.Preview;
import uk.ac.kcl.medtraj.api.ingest.ImportMode;
import uk.ac.kcl.medtraj.api.ingest.IngestService;
import uk.ac.kcl.medtraj.api.ingest.JobDto;
import uk.ac.kcl.medtraj.api.project.ProjectRole;
import uk.ac.kcl.medtraj.api.security.CurrentUserService;
import uk.ac.kcl.medtraj.api.security.ProjectAccessService;
import uk.ac.kcl.medtraj.api.security.ProjectAccessService.ProjectAccess;

import java.util.List;

/**
 * Database connections (administrators) and SQL imports into projects (analysts).
 * Admin paths are protected by the ROLE_ADMIN rule on /api/admin/** in SecurityConfig.
 */
@RestController
@RequiredArgsConstructor
public class DataSourceController {

    private final DataSourceService dataSources;
    private final IngestService ingest;
    private final ProjectAccessService access;
    private final CurrentUserService currentUser;
    private final AuditService audit;

    /** @param mode REPLACE (default) or APPEND; ignored by preview */
    public record ImportRequest(@NotNull Long dataSourceId, @NotNull Kind kind,
                                @NotBlank @Size(max = 20000) String sql, ImportMode mode) {
        public ImportMode modeOrDefault() {
            return mode == null ? ImportMode.REPLACE : mode;
        }
    }

    // ------------------------------------------------------------------ administration

    @GetMapping("/api/admin/datasources")
    public List<DataSourceDto> list() {
        return dataSources.list();
    }

    @PostMapping("/api/admin/datasources")
    @ResponseStatus(HttpStatus.CREATED)
    public DataSourceDto create(@Valid @RequestBody DataSourceRequest request) {
        DataSourceDto d = dataSources.create(request, currentUser.username());
        audit.record(currentUser.username(), null, "DATASOURCE_CREATED", d.name() + " projects=" + d.projectIds());
        return d;
    }

    @PutMapping("/api/admin/datasources/{id}")
    public DataSourceDto update(@PathVariable Long id, @Valid @RequestBody DataSourceRequest request) {
        DataSourceDto d = dataSources.update(id, request);
        audit.record(currentUser.username(), null, "DATASOURCE_UPDATED", d.name() + " projects=" + d.projectIds()
                + (request.password() != null ? " (password changed)" : ""));
        return d;
    }

    @DeleteMapping("/api/admin/datasources/{id}")
    public ResponseEntity<Void> delete(@PathVariable Long id) {
        dataSources.delete(id);
        audit.record(currentUser.username(), null, "DATASOURCE_DELETED", String.valueOf(id));
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/api/admin/datasources/{id}/test")
    public ConnectionTest test(@PathVariable Long id) {
        return dataSources.test(id);
    }

    // ------------------------------------------------------------------ project use

    @GetMapping("/api/projects/{projectId}/datasources")
    public List<DataSourceSummary> forProject(@PathVariable Long projectId) {
        access.require(projectId, ProjectRole.ANALYST);
        return dataSources.forProject(projectId);
    }

    @PostMapping("/api/projects/{projectId}/imports/preview")
    public Preview preview(@PathVariable Long projectId, @Valid @RequestBody ImportRequest request) {
        ProjectAccess a = access.require(projectId, ProjectRole.ANALYST);
        Preview p = dataSources.preview(request.dataSourceId(), projectId, request.kind(), request.sql());
        audit.record(a.user().getUsername(), projectId, "IMPORT_PREVIEW",
                "connection " + request.dataSourceId() + ": " + request.sql());
        return p;
    }

    @PostMapping("/api/projects/{projectId}/imports")
    public ResponseEntity<JobDto> startImport(@PathVariable Long projectId, @Valid @RequestBody ImportRequest request) {
        ProjectAccess a = access.require(projectId, ProjectRole.ANALYST);
        JobDto job = ingest.importFromDatabase(projectId, request.dataSourceId(), request.kind(), request.sql(),
                request.modeOrDefault(), a.user().getUsername());
        audit.record(a.user().getUsername(), projectId, "IMPORT_" + request.kind(),
                "connection " + request.dataSourceId() + " " + request.modeOrDefault() + " job " + job.id() + ": "
                        + request.sql());
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(job);
    }
}
