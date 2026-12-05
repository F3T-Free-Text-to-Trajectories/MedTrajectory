package uk.ac.kcl.medtraj.api.project;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import uk.ac.kcl.medtraj.api.audit.AuditEvent;
import uk.ac.kcl.medtraj.api.audit.AuditEventRepository;
import uk.ac.kcl.medtraj.api.audit.AuditService;
import uk.ac.kcl.medtraj.api.project.ProjectDtos.CreateProjectRequest;
import uk.ac.kcl.medtraj.api.project.ProjectDtos.MemberDto;
import uk.ac.kcl.medtraj.api.project.ProjectDtos.MemberRequest;
import uk.ac.kcl.medtraj.api.project.ProjectDtos.ProjectDto;
import uk.ac.kcl.medtraj.api.project.ProjectDtos.ScopeDto;
import uk.ac.kcl.medtraj.api.project.ProjectDtos.ScopeRequest;
import uk.ac.kcl.medtraj.api.project.ProjectDtos.SettingsDto;
import uk.ac.kcl.medtraj.api.project.ProjectDtos.UpdateProjectRequest;
import uk.ac.kcl.medtraj.api.security.CurrentUserService;
import uk.ac.kcl.medtraj.api.security.ProjectAccessService;
import uk.ac.kcl.medtraj.api.security.ProjectAccessService.ProjectAccess;

import java.util.List;

@RestController
@RequestMapping("/api/projects")
@RequiredArgsConstructor
public class ProjectController {

    private final ProjectService projects;
    private final ProjectAccessService access;
    private final CurrentUserService currentUser;
    private final AuditService audit;
    private final AuditEventRepository auditEvents;
    private final uk.ac.kcl.medtraj.api.extraction.ExtractionOptions extractionOptions;

    @GetMapping
    public List<ProjectDto> list() {
        return projects.listFor(currentUser.require());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('ADMIN')")
    public ProjectDto create(@Valid @RequestBody CreateProjectRequest request) {
        ProjectDto p = projects.create(request, currentUser.require());
        audit.record(currentUser.username(), p.id(), "PROJECT_CREATED", p.name());
        return p;
    }

    @GetMapping("/{id}")
    public ProjectDto get(@PathVariable Long id) {
        ProjectAccess a = access.require(id, ProjectRole.VIEWER);
        return projects.get(id, a.role());
    }

    @PutMapping("/{id}")
    public ProjectDto update(@PathVariable Long id, @Valid @RequestBody UpdateProjectRequest request) {
        ProjectAccess a = access.require(id, ProjectRole.OWNER);
        return projects.update(id, request, a.role());
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Void> delete(@PathVariable Long id) {
        access.require(id, ProjectRole.OWNER);
        projects.delete(id);
        audit.record(currentUser.username(), id, "PROJECT_DELETED", null);
        return ResponseEntity.noContent().build();
    }

    // ------------------------------------------------------------------ members

    @GetMapping("/{id}/members")
    public List<MemberDto> members(@PathVariable Long id) {
        access.require(id, ProjectRole.VIEWER);
        return projects.members(id);
    }

    @PutMapping("/{id}/members")
    public MemberDto setMember(@PathVariable Long id, @Valid @RequestBody MemberRequest request) {
        access.require(id, ProjectRole.OWNER);
        MemberDto m = projects.setMember(id, request.userId(), request.role());
        audit.record(currentUser.username(), id, "MEMBER_SET", m.username() + "=" + m.role());
        return m;
    }

    @DeleteMapping("/{id}/members/{userId}")
    public ResponseEntity<Void> removeMember(@PathVariable Long id, @PathVariable Long userId) {
        access.require(id, ProjectRole.OWNER);
        projects.removeMember(id, userId);
        audit.record(currentUser.username(), id, "MEMBER_REMOVED", String.valueOf(userId));
        return ResponseEntity.noContent().build();
    }

    // ------------------------------------------------------------------ scope & settings

    @GetMapping("/{id}/scope")
    public ScopeDto scope(@PathVariable Long id) {
        access.require(id, ProjectRole.VIEWER);
        return projects.scope(id);
    }

    @PutMapping("/{id}/scope")
    public ScopeDto setScope(@PathVariable Long id, @Valid @RequestBody ScopeRequest request) {
        access.require(id, ProjectRole.OWNER);
        ScopeDto s = projects.setScope(id, request.conceptIds());
        audit.record(currentUser.username(), id, "SCOPE_CHANGED", s.conceptIds().size() + " concepts, v" + s.scopeVersion());
        return s;
    }

    @PutMapping("/{id}/settings")
    public SettingsDto updateSettings(@PathVariable Long id, @Valid @RequestBody SettingsDto request) {
        access.require(id, ProjectRole.OWNER);
        SettingsDto s = projects.updateSettings(id, request);
        audit.record(currentUser.username(), id, "SETTINGS_CHANGED", s.toString());
        return s;
    }

    @PutMapping("/{id}/extraction")
    public ProjectDtos.ExtractionDto updateExtraction(@PathVariable Long id, @Valid @RequestBody ProjectDtos.ExtractionDto request) {
        access.require(id, ProjectRole.OWNER);
        String[] v = extractionOptions.validate(request.mode(), request.hybridBase());
        ProjectDtos.ExtractionDto e = projects.updateExtraction(id, v[0], v[1]);
        audit.record(currentUser.username(), id, "EXTRACTION_CHANGED",
                "mode=" + orDefault(e.mode()) + ", hybrid base=" + orDefault(e.hybridBase()));
        return e;
    }

    private static String orDefault(String v) {
        return v == null ? "default" : v;
    }

    @GetMapping("/{id}/audit")
    public List<AuditEvent> audit(@PathVariable Long id) {
        access.require(id, ProjectRole.OWNER);
        return auditEvents.findTop200ByProjectIdOrderByTimestampDesc(id);
    }
}
