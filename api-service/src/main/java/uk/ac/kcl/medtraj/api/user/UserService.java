package uk.ac.kcl.medtraj.api.user;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import uk.ac.kcl.medtraj.api.user.UserDtos.CreateUserRequest;
import uk.ac.kcl.medtraj.api.user.UserDtos.UpdateUserRequest;
import uk.ac.kcl.medtraj.api.user.UserDtos.UserDto;

import java.time.Instant;
import java.util.List;

@Service
@RequiredArgsConstructor
public class UserService {

    private final AppUserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final RegistrationRequestRepository registrations;

    /** A user update and, in words, what it changed (for the audit log). */
    public record Updated(UserDto user, String changes) {
    }

    @Transactional(readOnly = true)
    public List<UserDto> list() {
        return users.findAllByOrderByUsernameAsc().stream().map(UserDto::of).toList();
    }

    @Transactional
    public UserDto create(CreateUserRequest r) {
        if (users.existsByUsernameIgnoreCase(r.username())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Username already exists");
        }
        String email = cleanEmail(r.email());
        requireFreeEmail(email, null);
        AppUser u = new AppUser();
        u.setUsername(r.username().trim());
        u.setDisplayName(r.displayName() == null || r.displayName().isBlank() ? r.username() : r.displayName().trim());
        u.setEmail(email);
        u.setPasswordHash(passwordEncoder.encode(r.password()));
        u.setAdmin(r.admin());
        u.setMappingReviewer(r.mappingReviewer());
        return UserDto.of(users.save(u));
    }

    @Transactional
    public UserDto update(Long id, UpdateUserRequest r, AppUser actingUser) {
        return updateWithChanges(id, r, actingUser).user();
    }

    /**
     * Applies an administrator's changes. A blank display name falls back to the username; a blank email removes it; an
     * email must not belong to another user or a pending account request.
     */
    @Transactional
    public Updated updateWithChanges(Long id, UpdateUserRequest r, AppUser actingUser) {
        AppUser u = users.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        List<String> changes = new java.util.ArrayList<>();
        if (r.displayName() != null) {
            String name = r.displayName().isBlank() ? u.getUsername() : r.displayName().strip().replaceAll("\\s+", " ");
            if (!name.equals(u.getDisplayName())) changes.add("display name \"" + u.getDisplayName() + "\" -> \"" + name + "\"");
            u.setDisplayName(name);
        }
        if (r.email() != null) {
            String email = cleanEmail(r.email());
            if (!java.util.Objects.equals(email, u.getEmail())) {
                requireFreeEmail(email, u.getId());
                changes.add("email " + (u.getEmail() == null ? "(none)" : u.getEmail()) + " -> " + (email == null ? "(none)" : email));
            }
            u.setEmail(email);
        }
        if (r.admin() != null && r.admin() != u.isAdmin()) changes.add(r.admin() ? "made admin" : "admin removed");
        if (r.mappingReviewer() != null && r.mappingReviewer() != u.isMappingReviewer()) {
            changes.add(r.mappingReviewer() ? "made mapping reviewer" : "mapping reviewer removed");
        }
        if (r.enabled() != null && r.enabled() != u.isEnabled()) changes.add(r.enabled() ? "enabled" : "disabled");
        if (r.password() != null && !r.password().isBlank()) changes.add("password reset");
        if (r.admin() != null) {
            if (u.getId().equals(actingUser.getId()) && !r.admin()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "You cannot remove your own admin role");
            }
            u.setAdmin(r.admin());
        }
        if (r.mappingReviewer() != null) u.setMappingReviewer(r.mappingReviewer());
        if (r.enabled() != null) {
            if (u.getId().equals(actingUser.getId()) && !r.enabled()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "You cannot disable your own account");
            }
            u.setEnabled(r.enabled());
        }
        if (r.password() != null && !r.password().isBlank()) u.setPasswordHash(passwordEncoder.encode(r.password()));
        return new Updated(UserDto.of(u), String.join("; ", changes));
    }

    private static String cleanEmail(String email) {
        return email == null || email.isBlank() ? null : email.strip().toLowerCase(java.util.Locale.ROOT);
    }

    /** One account per email address, as for account requests. */
    private void requireFreeEmail(String email, Long self) {
        if (email == null) return;
        boolean taken = self == null ? users.existsByEmailIgnoreCase(email) : users.existsByEmailIgnoreCaseAndIdNot(email, self);
        if (taken || registrations.existsByEmailIgnoreCaseAndStatus(email, RegistrationRequest.Status.PENDING)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Another account or a pending account request already uses " + email);
        }
    }

    @Transactional
    public AppUser authenticate(String username, String password) {
        AppUser u = users.findByUsernameIgnoreCase(username.trim()).orElse(null);
        if (u == null || !u.isEnabled() || !passwordEncoder.matches(password, u.getPasswordHash())) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid username or password");
        }
        u.setLastLoginAt(Instant.now());
        return u;
    }

    @Transactional
    public void changePassword(Long userId, String current, String next) {
        AppUser u = users.findById(userId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (!passwordEncoder.matches(current, u.getPasswordHash())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Current password is incorrect");
        }
        u.setPasswordHash(passwordEncoder.encode(next));
    }
}
