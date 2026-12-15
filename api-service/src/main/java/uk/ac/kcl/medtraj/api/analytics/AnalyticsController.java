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
import uk.ac.kcl.medtraj.api.dictionary.DictionaryProperties;
import uk.ac.kcl.medtraj.api.dictionary.DictionaryService;
import uk.ac.kcl.medtraj.api.dictionary.MappedCsv;
import uk.ac.kcl.medtraj.api.dictionary.ReleaseSnapshot;
import uk.ac.kcl.medtraj.api.fhir.FhirExportService;
import uk.ac.kcl.medtraj.api.fhir.FhirSupport;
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
    private final DictionaryService dictionary;
    private final DictionaryProperties dictionaryProps;
    private final FhirExportService fhir;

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

    /**
     * A research-ready CSV. With {@code map=<system>} (concept mappings switched on, and a dictionary release chosen
     * for the project) the same CSV comes zipped with a manifest, with mapped columns appended after the existing ones.
     */
    @GetMapping("/export/{kind}.csv")
    public void export(@PathVariable Long projectId, @PathVariable String kind,
                       @RequestParam(required = false) String map, HttpServletResponse response) throws IOException {
        ProjectAccess a = access.require(projectId, ProjectRole.ANALYST);
        ExportKind k;
        try {
            k = ExportKind.valueOf(kind.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown export " + kind);
        }
        String name = "project-" + projectId + "-" + kind.toLowerCase(Locale.ROOT) + "-" + LocalDate.now();
        if (map != null && !map.isBlank()) {
            exportMapped(a, projectId, k, map.trim().toUpperCase(Locale.ROOT), name, response);
            return;
        }
        audit.record(a.user().getUsername(), projectId, "EXPORT", k.name());
        response.setContentType("text/csv");
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setHeader("Content-Disposition", "attachment; filename=\"" + name + ".csv\"");
        analytics.export(projectId, k, response.getWriter());
    }

    private void exportMapped(ProjectAccess a, Long projectId, ExportKind k, String system, String name,
                              HttpServletResponse response) throws IOException {
        if (!dictionaryProps.isMappingsEnabled()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Concept mappings are switched off");
        }
        ReleaseSnapshot snap = dictionary.projectSnapshot(projectId);
        if (snap == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Choose a dictionary release for this project first");
        }
        if (snap.system(system).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Dictionary release " + snap.version() + " has no " + system);
        }
        audit.record(a.user().getUsername(), projectId, "EXPORT", k.name() + " map=" + system + " dictionary=" + snap.version());
        java.nio.file.Path tmp = java.nio.file.Files.createTempFile("medtraj-export-", ".csv");
        try {
            try (java.io.Writer w = java.nio.file.Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) {
                analytics.export(projectId, k, w);
            }
            response.setContentType("application/zip");
            response.setHeader("Content-Disposition", "attachment; filename=\"" + name + "-" + system.toLowerCase(Locale.ROOT) + ".zip\"");
            try (java.util.zip.ZipOutputStream zip = new java.util.zip.ZipOutputStream(response.getOutputStream());
                 java.io.Reader r = java.nio.file.Files.newBufferedReader(tmp, StandardCharsets.UTF_8)) {
                zip.putNextEntry(new java.util.zip.ZipEntry(name + "-" + system.toLowerCase(Locale.ROOT) + ".csv"));
                java.io.Writer w = new java.io.OutputStreamWriter(new NonClosing(zip), StandardCharsets.UTF_8);
                MappedCsv.append(r, w, snap, system);
                zip.closeEntry();
                zip.putNextEntry(new java.util.zip.ZipEntry("manifest.json"));
                zip.write(MappedCsv.manifest(snap, system, k.name(), projectId).getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        } finally {
            java.nio.file.Files.deleteIfExists(tmp);
        }
    }

    /** Lets the CSV printer close its writer without closing the zip around it. */
    private static final class NonClosing extends java.io.FilterOutputStream {
        NonClosing(java.io.OutputStream out) {
            super(out);
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            out.write(b, off, len);
        }

        @Override
        public void close() throws IOException {
            flush();
        }
    }

    /** One patient's trajectory as a FHIR R4 Bundle (ANALYST and above, audited). */
    @GetMapping(value = "/export/fhir/patient/{patientId}", produces = "application/fhir+json")
    public String fhirPatient(@PathVariable Long projectId, @PathVariable String patientId) {
        requireFhir();
        ProjectAccess a = access.require(projectId, ProjectRole.ANALYST);
        String body = FhirSupport.json(fhir.patientBundle(projectId, patientId), true);
        audit.record(a.user().getUsername(), projectId, "EXPORT", "FHIR patient " + patientId);
        return body;
    }

    /** Every patient's trajectory as FHIR R4 resources, one per line (ANALYST and above, audited). */
    @GetMapping("/export/fhir.ndjson")
    public void fhirProject(@PathVariable Long projectId, HttpServletResponse response) throws IOException {
        requireFhir();
        ProjectAccess a = access.require(projectId, ProjectRole.ANALYST);
        audit.record(a.user().getUsername(), projectId, "EXPORT", "FHIR ndjson");
        response.setContentType("application/fhir+ndjson");
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setHeader("Content-Disposition", "attachment; filename=\"project-" + projectId + "-fhir-"
                + LocalDate.now() + ".ndjson\"");
        fhir.ndjson(projectId, response.getWriter());
    }

    private void requireFhir() {
        if (!dictionaryProps.isFhirExportEnabled()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "FHIR export is switched off (medtraj.export.fhir.enabled)");
        }
    }
}
