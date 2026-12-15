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

    @Transactional(readOnly = true)
    public List<UserDto> list() {
        return users.findAllByOrderByUsernameAsc().stream().map(UserDto::of).toList();
    }

    @Transactional
    public UserDto create(CreateUserRequest r) {
        if (users.existsByUsernameIgnoreCase(r.username())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Username already exists");
        }
        AppUser u = new AppUser();
        u.setUsername(r.username().trim());
        u.setDisplayName(r.displayName() == null || r.displayName().isBlank() ? r.username() : r.displayName().trim());
        u.setEmail(r.email());
        u.setPasswordHash(passwordEncoder.encode(r.password()));
        u.setAdmin(r.admin());
        u.setMappingReviewer(r.mappingReviewer());
        return UserDto.of(users.save(u));
    }

    @Transactional
    public UserDto update(Long id, UpdateUserRequest r, AppUser actingUser) {
        AppUser u = users.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (r.displayName() != null) u.setDisplayName(r.displayName());
        if (r.email() != null) u.setEmail(r.email());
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
        return UserDto.of(u);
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
