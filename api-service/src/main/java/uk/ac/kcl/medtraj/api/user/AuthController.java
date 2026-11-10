package uk.ac.kcl.medtraj.api.user;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import uk.ac.kcl.medtraj.api.audit.AuditService;
import uk.ac.kcl.medtraj.api.security.CurrentUserService;
import uk.ac.kcl.medtraj.api.security.TokenService;
import uk.ac.kcl.medtraj.api.user.UserDtos.ChangePasswordRequest;
import uk.ac.kcl.medtraj.api.user.UserDtos.LoginRequest;
import uk.ac.kcl.medtraj.api.user.UserDtos.LoginResponse;
import uk.ac.kcl.medtraj.api.user.UserDtos.UserDto;
import uk.ac.kcl.medtraj.api.user.UserDtos.UserSummary;

import java.util.List;

@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class AuthController {

    private final UserService userService;
    private final TokenService tokenService;
    private final CurrentUserService currentUser;
    private final AppUserRepository users;
    private final AuditService audit;

    @PostMapping("/auth/login")
    public LoginResponse login(@Valid @RequestBody LoginRequest request) {
        AppUser user;
        try {
            user = userService.authenticate(request.username(), request.password());
        } catch (RuntimeException e) {
            audit.record(request.username(), null, "LOGIN_FAILED", null);
            throw e;
        }
        TokenService.IssuedToken token = tokenService.issue(user);
        audit.record(user.getUsername(), null, "LOGIN", null);
        return new LoginResponse(token.token(), token.expiresAt(), UserDto.of(user));
    }

    @GetMapping("/auth/me")
    public UserDto me() {
        return UserDto.of(currentUser.require());
    }

    @PostMapping("/auth/change-password")
    public ResponseEntity<Void> changePassword(@Valid @RequestBody ChangePasswordRequest request) {
        AppUser u = currentUser.require();
        userService.changePassword(u.getId(), request.currentPassword(), request.newPassword());
        audit.record(u.getUsername(), null, "PASSWORD_CHANGED", null);
        return ResponseEntity.noContent().build();
    }

    /** Directory of active users, used by project owners when adding members. */
    @GetMapping("/users")
    public List<UserSummary> directory() {
        currentUser.require();
        return users.findAllByOrderByUsernameAsc().stream().filter(AppUser::isEnabled).map(UserSummary::of).toList();
    }
}
