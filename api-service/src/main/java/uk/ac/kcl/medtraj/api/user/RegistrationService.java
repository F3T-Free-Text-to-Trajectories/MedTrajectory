package uk.ac.kcl.medtraj.api.user;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import uk.ac.kcl.medtraj.api.config.ApiProperties;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Self-registration: anyone can ask for an account from the sign-in page; an administrator approves or declines
 * each request. Approval creates an ordinary user (no projects; project owners add members as before).
 */
@Service
@RequiredArgsConstructor
public class RegistrationService {

    private final RegistrationRequestRepository requests;
    private final AppUserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final ApiProperties props;

    /** Recent requests per network address, for the hourly limit (kept in memory; a restart clears it). */
    private final Map<String, Deque<Instant>> recent = new ConcurrentHashMap<>();

    public record RegisterRequest(
            @NotBlank @Size(min = 3, max = 100) @Pattern(regexp = "[A-Za-z0-9._@-]+") String username,
            @Size(max = 200) String displayName,
            @NotBlank @Email @Size(max = 200) String email,
            @NotBlank @Size(min = 8, max = 200) String password,
            @Size(max = 1000) String note) {
    }

    public record RequestDto(Long id, String username, String displayName, String email, String note, String status,
                             Instant createdAt, String decidedBy, Instant decidedAt, String reason, Long userId) {
        static RequestDto of(RegistrationRequest r) {
            return new RequestDto(r.getId(), r.getUsername(), r.getDisplayName(), r.getEmail(), r.getNote(),
                    r.getStatus().name(), r.getCreatedAt(), r.getDecidedBy(), r.getDecidedAt(), r.getReason(), r.getUserId());
        }
    }

    public record ApproveRequest(boolean admin, boolean mappingReviewer) {
    }

    public record RejectRequest(@Size(max = 500) String reason) {
    }

    public boolean enabled() {
        return props.getSecurity().isSelfRegistration();
    }

    @Transactional
    public RegistrationRequest register(RegisterRequest r, String address) {
        if (!enabled()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        String username = r.username().strip();
        String email = r.email().strip().toLowerCase(Locale.ROOT);
        if (users.existsByUsernameIgnoreCase(username)
                || requests.existsByUsernameIgnoreCaseAndStatus(username, RegistrationRequest.Status.PENDING)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "That username is taken; choose another");
        }
        if (users.existsByEmailIgnoreCase(email)
                || requests.existsByEmailIgnoreCaseAndStatus(email, RegistrationRequest.Status.PENDING)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "An account or request already uses that email address; ask an administrator if you need help");
        }
        if (requests.countByStatus(RegistrationRequest.Status.PENDING) >= props.getSecurity().getMaxPendingRegistrations()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Too many account requests are waiting for review; please try again later");
        }
        throttle(address);
        RegistrationRequest q = new RegistrationRequest();
        q.setUsername(username);
        q.setDisplayName(blankToNull(r.displayName()));
        q.setEmail(email);
        q.setNote(blankToNull(r.note()));
        q.setPasswordHash(passwordEncoder.encode(r.password()));
        return requests.save(q);
    }

    private void throttle(String address) {
        Instant now = Instant.now();
        Deque<Instant> times = recent.computeIfAbsent(address == null ? "?" : address, k -> new ArrayDeque<>());
        synchronized (times) {
            while (!times.isEmpty() && times.peekFirst().isBefore(now.minus(Duration.ofHours(1)))) times.pollFirst();
            if (times.size() >= props.getSecurity().getRegistrationsPerHour()) {
                throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                        "Too many account requests from your network; please try again in an hour");
            }
            times.addLast(now);
        }
    }

    /**
     * What to tell someone who signed in with the username and password of a request rather than a user: that it is
     * awaiting approval, or was declined. Empty when the password does not match (so nothing is revealed).
     */
    @Transactional(readOnly = true)
    public Optional<String> signInMessage(String username, String password) {
        if (username == null || password == null || users.existsByUsernameIgnoreCase(username)) return Optional.empty();
        return requests.findFirstByUsernameIgnoreCaseOrderByCreatedAtDesc(username.strip())
                .filter(r -> r.getStatus() != RegistrationRequest.Status.APPROVED)
                .filter(r -> passwordEncoder.matches(password, r.getPasswordHash()))
                .map(r -> r.getStatus() == RegistrationRequest.Status.PENDING
                        ? "Your account request is awaiting approval by an administrator"
                        : "Your account request was not approved" + (r.getReason() == null ? "" : ": " + r.getReason()));
    }

    @Transactional(readOnly = true)
    public List<RequestDto> pending() {
        return requests.findByStatusOrderByCreatedAtAsc(RegistrationRequest.Status.PENDING).stream().map(RequestDto::of).toList();
    }

    /** The latest decided requests, newest first. */
    @Transactional(readOnly = true)
    public List<RequestDto> decided() {
        return requests.findTop100ByStatusNotOrderByDecidedAtDesc(RegistrationRequest.Status.PENDING).stream()
                .map(RequestDto::of).toList();
    }

    @Transactional(readOnly = true)
    public long pendingCount() {
        return requests.countByStatus(RegistrationRequest.Status.PENDING);
    }

    @Transactional
    public RegistrationRequest approve(Long id, ApproveRequest a, String adminUsername) {
        RegistrationRequest r = pendingRequest(id);
        if (users.existsByUsernameIgnoreCase(r.getUsername())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A user called " + r.getUsername()
                    + " was created since this request; decline it and ask them to choose another username");
        }
        if (users.existsByEmailIgnoreCase(r.getEmail())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A user with " + r.getEmail() + " was created since this request");
        }
        AppUser u = new AppUser();
        u.setUsername(r.getUsername());
        u.setDisplayName(r.getDisplayName());
        u.setEmail(r.getEmail());
        u.setPasswordHash(r.getPasswordHash());
        u.setAdmin(a != null && a.admin());
        u.setMappingReviewer(a != null && a.mappingReviewer());
        u = users.save(u);
        r.setStatus(RegistrationRequest.Status.APPROVED);
        r.setDecidedBy(adminUsername);
        r.setDecidedAt(Instant.now());
        r.setUserId(u.getId());
        return requests.save(r);
    }

    @Transactional
    public RegistrationRequest reject(Long id, RejectRequest rr, String adminUsername) {
        RegistrationRequest r = pendingRequest(id);
        r.setStatus(RegistrationRequest.Status.REJECTED);
        r.setDecidedBy(adminUsername);
        r.setDecidedAt(Instant.now());
        r.setReason(rr == null ? null : blankToNull(rr.reason()));
        return requests.save(r);
    }

    private RegistrationRequest pendingRequest(Long id) {
        RegistrationRequest r = requests.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown request " + id));
        if (r.getStatus() != RegistrationRequest.Status.PENDING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This request was already " + r.getStatus().name().toLowerCase(Locale.ROOT));
        }
        return r;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
