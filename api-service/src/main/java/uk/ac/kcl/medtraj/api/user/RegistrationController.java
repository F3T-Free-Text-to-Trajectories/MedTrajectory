package uk.ac.kcl.medtraj.api.user;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import uk.ac.kcl.medtraj.api.audit.AuditService;
import uk.ac.kcl.medtraj.api.security.CurrentUserService;

import java.util.List;
import java.util.Map;

/** Account requests: sent from the sign-in page without signing in; decided by administrators. */
@RestController
@RequiredArgsConstructor
public class RegistrationController {

    private final RegistrationService registrations;
    private final AuditService audit;
    private final CurrentUserService currentUser;

    /** Whether the sign-in page offers "Request an account". */
    @GetMapping("/api/auth/registration")
    public Map<String, Boolean> enabled() {
        return Map.of("enabled", registrations.enabled());
    }

    @PostMapping("/api/auth/register")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, String> register(@Valid @RequestBody RegistrationService.RegisterRequest r, HttpServletRequest http) {
        RegistrationRequest q = registrations.register(r, http.getRemoteAddr());
        audit.record(q.getUsername(), null, "REGISTRATION_REQUESTED", "request #" + q.getId() + " (" + q.getEmail() + ")");
        return Map.of("status", "PENDING", "message", "Your request has been sent. You can sign in once an administrator approves it.");
    }

    @GetMapping("/api/admin/registrations")
    public Map<String, List<RegistrationService.RequestDto>> list() {
        return Map.of("pending", registrations.pending(), "decided", registrations.decided());
    }

    @GetMapping("/api/admin/registrations/count")
    public Map<String, Long> count() {
        return Map.of("pending", registrations.pendingCount());
    }

    @PostMapping("/api/admin/registrations/{id}/approve")
    public RegistrationService.RequestDto approve(@PathVariable Long id, @RequestBody(required = false) RegistrationService.ApproveRequest a) {
        RegistrationRequest r = registrations.approve(id, a, currentUser.username());
        audit.record(currentUser.username(), null, "REGISTRATION_APPROVED", "request #" + id + ": user " + r.getUsername()
                + (a != null && a.admin() ? " (admin)" : "") + (a != null && a.mappingReviewer() ? " (mapping reviewer)" : ""));
        return RegistrationService.RequestDto.of(r);
    }

    @PostMapping("/api/admin/registrations/{id}/reject")
    public RegistrationService.RequestDto reject(@PathVariable Long id, @Valid @RequestBody(required = false) RegistrationService.RejectRequest rr) {
        RegistrationRequest r = registrations.reject(id, rr, currentUser.username());
        audit.record(currentUser.username(), null, "REGISTRATION_REJECTED", "request #" + id + " (" + r.getUsername() + ")");
        return RegistrationService.RequestDto.of(r);
    }
}
