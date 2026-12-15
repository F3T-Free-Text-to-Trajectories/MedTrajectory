package uk.ac.kcl.medtraj.api.project;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import uk.ac.kcl.medtraj.api.datasource.ExternalDataSource;
import uk.ac.kcl.medtraj.api.datasource.ExternalDataSourceRepository;
import uk.ac.kcl.medtraj.api.ingest.IngestionJobRepository;
import uk.ac.kcl.medtraj.api.ontology.MedicationConcept;
import uk.ac.kcl.medtraj.api.ontology.MedicationConceptRepository;
import uk.ac.kcl.medtraj.api.project.ProjectDtos.CreateProjectRequest;
import uk.ac.kcl.medtraj.api.project.ProjectDtos.MemberDto;
import uk.ac.kcl.medtraj.api.project.ProjectDtos.ProjectDto;
import uk.ac.kcl.medtraj.api.project.ProjectDtos.ScopeDto;
import uk.ac.kcl.medtraj.api.project.ProjectDtos.SettingsDto;
import uk.ac.kcl.medtraj.api.project.ProjectDtos.UpdateProjectRequest;
import uk.ac.kcl.medtraj.api.user.AppUser;
import uk.ac.kcl.medtraj.api.user.AppUserRepository;
import uk.ac.kcl.medtraj.common.search.DocumentStore;
import uk.ac.kcl.medtraj.core.analytics.AnalyticsConfig;
import uk.ac.kcl.medtraj.core.model.DrugClasses;
import uk.ac.kcl.medtraj.core.model.OntologyConcept;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class ProjectService {

    private final ProjectRepository projects;
    private final ProjectMembershipRepository memberships;
    private final MedicationConceptRepository concepts;
    private final AppUserRepository users;
    private final IngestionJobRepository jobs;
    private final DocumentStore documentStore;
    private final ExternalDataSourceRepository dataSources;

    private ProjectDto toDto(Project p, ProjectRole role) {
        return new ProjectDto(p.getId(), p.getName(), p.getDescription(), p.getCreatedAt(), p.getCreatedBy(), role,
                projects.countScope(p.getId()), p.getScopeVersion(), SettingsDto.of(p.getSettings()),
                ProjectDtos.ExtractionDto.of(p.getExtraction()), p.getDictionaryVersion());
    }

    private Project load(Long id) {
        return projects.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    @Transactional(readOnly = true)
    public List<ProjectDto> listFor(AppUser user) {
        if (user.isAdmin()) {
            return projects.findAllByOrderByNameAsc().stream().map(p -> toDto(p, ProjectRole.OWNER)).toList();
        }
        return memberships.findByUser(user.getId()).stream().map(m -> toDto(m.getProject(), m.getRole())).toList();
    }

    @Transactional(readOnly = true)
    public ProjectDto get(Long id, ProjectRole role) {
        return toDto(load(id), role);
    }

    /** Creates a project with the creator as owner and all active antipsychotics in scope. */
    @Transactional
    public ProjectDto create(CreateProjectRequest r, AppUser creator) {
        if (projects.existsByNameIgnoreCase(r.name().trim())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A project with this name already exists");
        }
        Project p = new Project();
        p.setName(r.name().trim());
        p.setDescription(r.description());
        p.setCreatedBy(creator.getUsername());
        Set<MedicationConcept> scope = new HashSet<>();
        for (MedicationConcept c : concepts.findByActiveTrue()) {
            if (DrugClasses.ANTIPSYCHOTIC.equals(c.getDrugClass())) scope.add(c);
        }
        p.setScope(scope);
        p = projects.save(p);
        memberships.save(new ProjectMembership(p, creator, ProjectRole.OWNER));
        return toDto(p, ProjectRole.OWNER);
    }

    @Transactional
    public ProjectDto update(Long id, UpdateProjectRequest r, ProjectRole role) {
        Project p = load(id);
        if (r.name() != null && !r.name().isBlank() && !r.name().trim().equalsIgnoreCase(p.getName())) {
            if (projects.existsByNameIgnoreCase(r.name().trim())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "A project with this name already exists");
            }
            p.setName(r.name().trim());
        }
        if (r.description() != null) p.setDescription(r.description());
        return toDto(p, role);
    }

    /** Deletes the project, its memberships, jobs and every document in OpenSearch. */
    @Transactional
    public void delete(Long id) {
        Project p = load(id);
        for (ExternalDataSource d : dataSources.findAllGrantedTo(id)) d.getProjects().remove(p);
        documentStore.deleteProject(p.key());
        memberships.deleteAllForProject(id);
        jobs.deleteAllForProject(id);
        projects.delete(p);
    }

    // ------------------------------------------------------------------ members

    @Transactional(readOnly = true)
    public List<MemberDto> members(Long projectId) {
        return memberships.findByProject(projectId).stream().map(MemberDto::of).toList();
    }

    @Transactional
    public MemberDto setMember(Long projectId, Long userId, ProjectRole role) {
        Project p = load(projectId);
        AppUser u = users.findById(userId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown user"));
        ProjectMembership m = memberships.findMembership(projectId, userId).orElse(null);
        if (m == null) {
            m = memberships.save(new ProjectMembership(p, u, role));
        } else {
            if (m.getRole() == ProjectRole.OWNER && role != ProjectRole.OWNER) requireAnotherOwner(projectId);
            m.setRole(role);
        }
        return MemberDto.of(m);
    }

    @Transactional
    public void removeMember(Long projectId, Long userId) {
        ProjectMembership m = memberships.findMembership(projectId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Not a member"));
        if (m.getRole() == ProjectRole.OWNER) requireAnotherOwner(projectId);
        memberships.delete(m);
    }

    private void requireAnotherOwner(Long projectId) {
        if (memberships.countByRole(projectId, ProjectRole.OWNER) <= 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A project must keep at least one owner");
        }
    }

    // ------------------------------------------------------------------ scope & settings

    @Transactional(readOnly = true)
    public ScopeDto scope(Long projectId) {
        Project p = load(projectId);
        return new ScopeDto(p.getScopeVersion(), projects.findScope(projectId).stream().map(MedicationConcept::getId).toList());
    }

    @Transactional
    public ScopeDto setScope(Long projectId, List<String> conceptIds) {
        Project p = load(projectId);
        Set<MedicationConcept> scope = new LinkedHashSet<>(concepts.findAllById(conceptIds));
        if (scope.size() != new HashSet<>(conceptIds).size()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown medication concept in scope");
        }
        p.getScope().clear();
        p.getScope().addAll(scope);
        p.setScopeVersion(p.getScopeVersion() + 1);
        p.touchData();
        return new ScopeDto(p.getScopeVersion(), scope.stream().map(MedicationConcept::getId).toList());
    }

    @Transactional(readOnly = true)
    public List<OntologyConcept> scopeConcepts(Long projectId) {
        return projects.findScope(projectId).stream().map(MedicationConcept::toCore).toList();
    }

    /**
     * Sets the project's extraction type (already validated). The scope version is bumped so the extraction
     * service picks it up with the next note it processes.
     */
    @Transactional
    public ProjectDtos.ExtractionDto updateExtraction(Long projectId, String mode, String hybridBase) {
        Project p = load(projectId);
        ExtractionSettings e = p.getExtraction();
        e.setMode(mode);
        e.setHybridBase(hybridBase);
        p.setScopeVersion(p.getScopeVersion() + 1);
        return ProjectDtos.ExtractionDto.of(e);
    }

    @Transactional(readOnly = true)
    public uk.ac.kcl.medtraj.common.pipeline.ExtractionChoice extractionChoice(Long projectId) {
        return load(projectId).getExtraction().toChoice();
    }

    @Transactional(readOnly = true)
    public int scopeVersion(Long projectId) {
        return load(projectId).getScopeVersion();
    }

    @Transactional
    public SettingsDto updateSettings(Long projectId, SettingsDto settings) {
        Project p = load(projectId);
        settings.applyTo(p.getSettings());
        p.touchData();
        return SettingsDto.of(p.getSettings());
    }

    @Transactional(readOnly = true)
    public AnalyticsConfig config(Long projectId) {
        return load(projectId).getSettings().toConfig();
    }

    @Transactional(readOnly = true)
    public long dataVersion(Long projectId) {
        return load(projectId).getDataVersion();
    }

    @Transactional
    public void touchData(Long projectId) {
        projects.bumpDataVersion(projectId);
    }
}
