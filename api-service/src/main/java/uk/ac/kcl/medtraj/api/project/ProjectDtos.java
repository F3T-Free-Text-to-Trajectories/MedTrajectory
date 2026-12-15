package uk.ac.kcl.medtraj.api.project;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;

public final class ProjectDtos {

    private ProjectDtos() {
    }

    public record ProjectDto(Long id, String name, String description, Instant createdAt, String createdBy,
                             ProjectRole myRole, long scopeSize, int scopeVersion, SettingsDto settings,
                             ExtractionDto extraction, String dictionaryVersion) {
    }

    public record CreateProjectRequest(@NotBlank @Size(max = 200) String name, @Size(max = 2000) String description) {
    }

    public record UpdateProjectRequest(@Size(min = 1, max = 200) String name, @Size(max = 2000) String description) {
    }

    public record MemberDto(Long userId, String username, String displayName, ProjectRole role) {
        static MemberDto of(ProjectMembership m) {
            return new MemberDto(m.getUser().getId(), m.getUser().getUsername(), m.getUser().getDisplayName(), m.getRole());
        }
    }

    public record MemberRequest(@NotNull Long userId, @NotNull ProjectRole role) {
    }

    public record ScopeDto(int scopeVersion, List<String> conceptIds) {
    }

    public record ScopeRequest(@NotNull List<String> conceptIds) {
    }

    /** Analytic assumptions with sensible bounds. */
    public record SettingsDto(@Min(7) @Max(730) int maxGapDays,
                              @Min(0) @Max(365) int graceDays,
                              @Min(0) @Max(365) int polypharmacyMinOverlapDays,
                              @Min(2) @Max(10) int psychotropicThreshold,
                              @Min(0) @Max(730) int switchWindowDays,
                              @Min(1) @Max(5) int minTrialsForTrs,
                              @Min(0) @Max(100) int suppressionThreshold) {

        static SettingsDto of(AnalyticsSettings s) {
            return new SettingsDto(s.getMaxGapDays(), s.getGraceDays(), s.getPolypharmacyMinOverlapDays(),
                    s.getPsychotropicThreshold(), s.getSwitchWindowDays(), s.getMinTrialsForTrs(),
                    s.getSuppressionThreshold());
        }

        void applyTo(AnalyticsSettings s) {
            s.setMaxGapDays(maxGapDays);
            s.setGraceDays(graceDays);
            s.setPolypharmacyMinOverlapDays(polypharmacyMinOverlapDays);
            s.setPsychotropicThreshold(psychotropicThreshold);
            s.setSwitchWindowDays(switchWindowDays);
            s.setMinTrialsForTrs(minTrialsForTrs);
            s.setSuppressionThreshold(suppressionThreshold);
        }
    }

    /** A project's extraction type; null or blank fields use the deployment's defaults. */
    public record ExtractionDto(@Size(max = 20) String mode, @Size(max = 20) String hybridBase) {
        static ExtractionDto of(ExtractionSettings s) {
            return new ExtractionDto(s.getMode(), s.getHybridBase());
        }
    }
}
