package uk.ac.kcl.medtraj.api.security;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import uk.ac.kcl.medtraj.api.project.Project;
import uk.ac.kcl.medtraj.api.project.ProjectMembershipRepository;
import uk.ac.kcl.medtraj.api.project.ProjectRepository;
import uk.ac.kcl.medtraj.api.project.ProjectRole;
import uk.ac.kcl.medtraj.api.user.AppUser;

/**
 * Enforces project-level authorisation. Users who are not members of a project receive
 * 404 (the project's existence is not disclosed); members without the required role get 403.
 * Global administrators act as owners of every project.
 */
@Service
@RequiredArgsConstructor
public class ProjectAccessService {

    private final CurrentUserService currentUser;
    private final ProjectRepository projects;
    private final ProjectMembershipRepository memberships;

    public record ProjectAccess(Project project, AppUser user, ProjectRole role) {
        public Long projectId() {
            return project.getId();
        }
    }

    public ProjectAccess require(Long projectId, ProjectRole minimum) {
        AppUser user = currentUser.require();
        Project project = projects.findById(projectId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Project not found"));
        if (user.isAdmin()) return new ProjectAccess(project, user, ProjectRole.OWNER);
        ProjectRole role = memberships.findMembership(projectId, user.getId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Project not found"))
                .getRole();
        if (!role.includes(minimum)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "This action requires the " + minimum + " role on the project");
        }
        return new ProjectAccess(project, user, role);
    }
}
