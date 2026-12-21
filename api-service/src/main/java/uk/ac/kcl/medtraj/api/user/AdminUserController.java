package uk.ac.kcl.medtraj.api.user;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import uk.ac.kcl.medtraj.api.audit.AuditEventRepository;
import uk.ac.kcl.medtraj.api.audit.AuditService;
import uk.ac.kcl.medtraj.api.security.CurrentUserService;
import uk.ac.kcl.medtraj.api.user.UserDtos.CreateUserRequest;
import uk.ac.kcl.medtraj.api.user.UserDtos.UpdateUserRequest;
import uk.ac.kcl.medtraj.api.user.UserDtos.UserDto;

import java.util.List;

/** User administration (ROLE_ADMIN only, enforced in SecurityConfig). */
@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
public class AdminUserController {

    private final UserService userService;
    private final CurrentUserService currentUser;
    private final AuditService audit;
    private final AuditEventRepository auditEvents;

    @GetMapping("/users")
    public List<UserDto> list() {
        return userService.list();
    }

    @PostMapping("/users")
    @ResponseStatus(HttpStatus.CREATED)
    public UserDto create(@Valid @RequestBody CreateUserRequest request) {
        UserDto u = userService.create(request);
        audit.record(currentUser.username(), null, "USER_CREATED", u.username() + (u.admin() ? " (admin)" : ""));
        return u;
    }

    @PutMapping("/users/{id}")
    public UserDto update(@PathVariable Long id, @Valid @RequestBody UpdateUserRequest request) {
        UserService.Updated r = userService.updateWithChanges(id, request, currentUser.require());
        UserDto u = r.user();
        audit.record(currentUser.username(), null, "USER_UPDATED", u.username() + (r.changes().isEmpty() ? "" : ": " + r.changes()));
        return u;
    }

    @GetMapping("/audit")
    public List<?> audit() {
        return auditEvents.findTop200ByOrderByTimestampDesc();
    }
}
