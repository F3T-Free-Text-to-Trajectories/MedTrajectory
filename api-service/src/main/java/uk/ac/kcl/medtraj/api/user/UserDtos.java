package uk.ac.kcl.medtraj.api.user;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.Instant;

public final class UserDtos {

    private UserDtos() {
    }

    public record UserDto(Long id, String username, String displayName, String email, boolean admin,
                          boolean mappingReviewer, boolean enabled, Instant createdAt, Instant lastLoginAt) {
        public static UserDto of(AppUser u) {
            return new UserDto(u.getId(), u.getUsername(), u.getDisplayName(), u.getEmail(), u.isAdmin(),
                    u.isMappingReviewer(), u.isEnabled(), u.getCreatedAt(), u.getLastLoginAt());
        }
    }

    /** Minimal public view used when adding project members. */
    public record UserSummary(Long id, String username, String displayName) {
        public static UserSummary of(AppUser u) {
            return new UserSummary(u.getId(), u.getUsername(), u.getDisplayName());
        }
    }

    public record CreateUserRequest(
            @NotBlank @Size(min = 3, max = 100) @Pattern(regexp = "[A-Za-z0-9._@-]+") String username,
            @Size(max = 200) String displayName,
            @Email @Size(max = 200) String email,
            @NotBlank @Size(min = 8, max = 200) String password,
            boolean admin,
            boolean mappingReviewer) {
    }

    public record UpdateUserRequest(@Size(max = 200) String displayName,
                                    @Email @Size(max = 200) String email,
                                    Boolean admin,
                                    Boolean mappingReviewer,
                                    Boolean enabled,
                                    @Size(min = 8, max = 200) String password) {
    }

    public record LoginRequest(@NotBlank String username, @NotBlank String password) {
    }

    public record LoginResponse(String token, Instant expiresAt, UserDto user) {
    }

    public record ChangePasswordRequest(@NotBlank String currentPassword,
                                        @NotBlank @Size(min = 8, max = 200) String newPassword) {
    }
}
