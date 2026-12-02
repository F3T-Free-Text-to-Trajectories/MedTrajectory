package uk.ac.kcl.medtraj.api.analytics;

import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import uk.ac.kcl.medtraj.api.analytics.AnalyticsService.CohortResponse;
import uk.ac.kcl.medtraj.api.analytics.AnalyticsService.ExportKind;
import uk.ac.kcl.medtraj.api.analytics.AnalyticsService.PatientFilter;
import uk.ac.kcl.medtraj.api.analytics.AnalyticsService.PatientRowsPage;
import uk.ac.kcl.medtraj.api.analytics.AnalyticsService.PatientSort;
import uk.ac.kcl.medtraj.api.analytics.AnalyticsService.TimelinesResponse;
import uk.ac.kcl.medtraj.api.analytics.AnalyticsService.TrajectoryResponse;
import uk.ac.kcl.medtraj.api.audit.AuditService;
import uk.ac.kcl.medtraj.api.project.ProjectRole;
import uk.ac.kcl.medtraj.api.security.ProjectAccessService;
import uk.ac.kcl.medtraj.api.security.ProjectAccessService.ProjectAccess;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Locale;

@RestController
@RequestMapping("/api/projects/{projectId}")
@RequiredArgsConstructor
public class AnalyticsController {

    private final ProjectAccessService access;
    private final AnalyticsService analytics;
    private final AuditService audit;

    /** Population-level, small-number-suppressed summary; available to every project member. */
    @GetMapping("/analytics/cohort")
    public CohortResponse cohort(@PathVariable Long projectId) {
        access.require(projectId, ProjectRole.VIEWER);
        return analytics.cohort(projectId);
    }

    /** Cohort timelines (calendar, aligned, sequences); suppressed, available to every project member. */
    @GetMapping("/analytics/cohort-timelines")
    public TimelinesResponse timelines(@PathVariable Long projectId) {
        access.require(projectId, ProjectRole.VIEWER);
        return analytics.timelines(projectId);
    }

    /** Stacked individual timelines (ANALYST and above, audited). */
    @GetMapping("/analytics/patient-timelines")
    public PatientRowsPage patientTimelines(@PathVariable Long projectId,
                                            @RequestParam(defaultValue = "ALL") PatientFilter filter,
                                            @RequestParam(defaultValue = "FIRST_TREATMENT") PatientSort sort,
                                            @RequestParam(defaultValue = "0") int page,
                                            @RequestParam(defaultValue = "40") int size) {
        ProjectAccess a = access.require(projectId, ProjectRole.ANALYST);
        PatientRowsPage p = analytics.patientRows(projectId, filter, sort, page, size);
        audit.record(a.user().getUsername(), projectId, "VIEW_PATIENT_TIMELINES",
                "filter=" + filter + " sort=" + sort + " page=" + p.page() + " rows=" + p.rows().size());
        return p;
    }

    /** Pseudonymised individual trajectory, for validation and research analysis (ANALYST and above). */
    @GetMapping("/patients/{patientId}/trajectory")
    public TrajectoryResponse trajectory(@PathVariable Long projectId, @PathVariable String patientId) {
        ProjectAccess a = access.require(projectId, ProjectRole.ANALYST);
        TrajectoryResponse t = analytics.trajectory(projectId, patientId);
        if (t.documents().isEmpty() && t.trajectory().observations().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No data for this patient");
        }
        audit.record(a.user().getUsername(), projectId, "VIEW_TRAJECTORY", patientId);
        return t;
    }

    @GetMapping("/export/{kind}.csv")
    public void export(@PathVariable Long projectId, @PathVariable String kind, HttpServletResponse response)
            throws IOException {
        ProjectAccess a = access.require(projectId, ProjectRole.ANALYST);
        ExportKind k;
        try {
            k = ExportKind.valueOf(kind.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown export " + kind);
        }
        audit.record(a.user().getUsername(), projectId, "EXPORT", k.name());
        response.setContentType("text/csv");
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setHeader("Content-Disposition", "attachment; filename=\"project-" + projectId + "-"
                + kind.toLowerCase(Locale.ROOT) + "-" + LocalDate.now() + ".csv\"");
        analytics.export(projectId, k, response.getWriter());
    }
}
