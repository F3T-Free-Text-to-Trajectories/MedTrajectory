package uk.ac.kcl.medtraj.api.dictionary;

import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import uk.ac.kcl.medtraj.api.audit.AuditService;
import uk.ac.kcl.medtraj.api.dictionary.DictionaryService.CodeDto;
import uk.ac.kcl.medtraj.api.dictionary.DictionaryService.ConceptDto;
import uk.ac.kcl.medtraj.api.dictionary.DictionaryService.LoadResult;
import uk.ac.kcl.medtraj.api.dictionary.DictionaryService.MappingDto;
import uk.ac.kcl.medtraj.api.dictionary.DictionaryService.MappingRequest;
import uk.ac.kcl.medtraj.api.dictionary.DictionaryService.ReleaseDto;
import uk.ac.kcl.medtraj.api.dictionary.DictionaryService.ReleaseRequest;
import uk.ac.kcl.medtraj.api.dictionary.DictionaryService.ReviewRequest;
import uk.ac.kcl.medtraj.api.dictionary.DictionaryService.SystemDto;
import uk.ac.kcl.medtraj.api.fhir.FhirPackage;
import uk.ac.kcl.medtraj.api.project.ProjectRole;
import uk.ac.kcl.medtraj.api.security.CurrentUserService;
import uk.ac.kcl.medtraj.api.security.ProjectAccessService;
import uk.ac.kcl.medtraj.api.user.AppUser;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Map;

/**
 * The concept dictionary (docs/CONCEPT-DICTIONARY.md). The concept list is always available; packs, mappings,
 * review and releases only when {@code medtraj.dictionary.mappings.enabled} is on.
 */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class DictionaryController {

    private final DictionaryService dictionary;
    private final DictionaryProperties props;
    private final AuditService audit;
    private final CurrentUserService currentUser;
    private final ProjectAccessService access;

    public record Features(boolean mappingsEnabled, boolean fhirExportEnabled, String canonicalBase, boolean placeholderBase) {
    }

    @GetMapping("/dictionary/features")
    public Features features() {
        return new Features(props.isMappingsEnabled(), props.isFhirExportEnabled(), props.getCanonicalBase(),
                props.placeholderBase());
    }

    @GetMapping("/dictionary/concepts")
    public List<ConceptDto> concepts() {
        return dictionary.listConcepts();
    }

    // ------------------------------------------------------------------ code systems and packs

    @GetMapping("/dictionary/systems")
    public List<SystemDto> systems() {
        requireMappings();
        return dictionary.listSystems();
    }

    @PostMapping(value = "/dictionary/systems/{id}/pack", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasRole('ADMIN')")
    public LoadResult loadPack(@PathVariable String id, @RequestPart("file") MultipartFile file,
                               @RequestParam(required = false) String release) throws IOException {
        requireMappings();
        LoadResult r;
        try (InputStream in = file.getInputStream()) {
            r = dictionary.loadPack(id, release, in);
        }
        audit.record(currentUser.username(), null, "DICTIONARY_PACK_LOADED",
                r.system().id() + " " + r.system().loadedRelease() + ": " + r.codes() + " codes");
        return r;
    }

    @PostMapping("/dictionary/systems/{id}/propose")
    @PreAuthorize("hasRole('ADMIN')")
    public Map<String, Integer> propose(@PathVariable String id) {
        requireMappings();
        int n = dictionary.propose(id, currentUser.username());
        audit.record(currentUser.username(), null, "DICTIONARY_MAPPINGS_PROPOSED", id + ": " + n);
        return Map.of("proposed", n);
    }

    @GetMapping("/dictionary/systems/{id}/codes")
    public List<CodeDto> codes(@PathVariable String id, @RequestParam(required = false) String q) {
        requireMappings();
        return dictionary.searchCodes(id, q);
    }

    // ------------------------------------------------------------------ mappings

    @GetMapping("/dictionary/mappings")
    public List<MappingDto> mappings(@RequestParam(required = false) String status,
                                     @RequestParam(required = false) String system) {
        requireMappings();
        return dictionary.listMappings(status, system);
    }

    @PostMapping("/dictionary/mappings")
    @ResponseStatus(HttpStatus.CREATED)
    public MappingDto addMapping(@Valid @RequestBody MappingRequest request) {
        requireMappings();
        AppUser user = currentUser.require();
        MappingDto m = dictionary.addMapping(request, user);
        audit.record(user.getUsername(), null, "DICTIONARY_MAPPING_ADDED",
                m.conceptId() + " " + m.predicate() + " " + m.systemId() + ":" + m.code());
        return m;
    }

    @PostMapping("/dictionary/mappings/{id}/review")
    public Map<String, String> review(@PathVariable Long id, @Valid @RequestBody ReviewRequest request) {
        requireMappings();
        AppUser user = currentUser.require();
        String[] change = dictionary.review(id, request, user);
        audit.record(user.getUsername(), null, "DICTIONARY_MAPPING_REVIEWED", change[0] + " -> " + change[1]);
        return Map.of("before", change[0], "after", change[1]);
    }

    // ------------------------------------------------------------------ releases

    @GetMapping("/dictionary/releases")
    public List<ReleaseDto> releases() {
        requireMappings();
        return dictionary.listReleases();
    }

    @PostMapping("/dictionary/releases")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('ADMIN')")
    public ReleaseDto createRelease(@Valid @RequestBody ReleaseRequest request) {
        requireMappings();
        ReleaseDto r = dictionary.createRelease(request, currentUser.username());
        audit.record(currentUser.username(), null, "DICTIONARY_RELEASED",
                r.version() + ": " + r.concepts() + " concepts, " + r.mappings() + " mappings");
        return r;
    }

    public record DoiRequest(String doi) {
    }

    @PutMapping("/dictionary/releases/{version}/doi")
    @PreAuthorize("hasRole('ADMIN')")
    public ReleaseDto setDoi(@PathVariable String version, @RequestBody DoiRequest request) {
        requireMappings();
        ReleaseDto r = dictionary.setDoi(version, request.doi());
        audit.record(currentUser.username(), null, "DICTIONARY_RELEASE_DOI", version + " " + r.doi());
        return r;
    }

    /** The open release: concepts, SSSOM mapping sets for open terminologies only, FHIR package, attribution. */
    @GetMapping("/dictionary/releases/{version}/open-release.zip")
    public void openRelease(@PathVariable String version, HttpServletResponse response) throws IOException {
        requireMappings();
        ReleaseSnapshot snap = dictionary.snapshot(version);
        response.setContentType("application/zip");
        response.setHeader("Content-Disposition", "attachment; filename=\"medtrajectory-dictionary-" + version + ".zip\"");
        OpenRelease.write(snap, response.getOutputStream());
    }

    /** The release as a FHIR NPM package (open terminologies only). */
    @GetMapping("/dictionary/releases/{version}/fhir-package.tgz")
    public void fhirPackage(@PathVariable String version, HttpServletResponse response) throws IOException {
        requireMappings();
        ReleaseSnapshot snap = dictionary.snapshot(version).openOnly();
        response.setContentType("application/gzip");
        response.setHeader("Content-Disposition", "attachment; filename=\"" + FhirPackage.NAME + "-" + version + ".tgz\"");
        FhirPackage.write(snap, response.getOutputStream());
    }

    // ------------------------------------------------------------------ projects

    public record ProjectReleaseRequest(String version) {
    }

    @PutMapping("/projects/{projectId}/dictionary-release")
    public Map<String, String> setProjectRelease(@PathVariable Long projectId, @RequestBody ProjectReleaseRequest request) {
        requireMappings();
        var a = access.require(projectId, ProjectRole.OWNER);
        String v = dictionary.setProjectRelease(projectId, request.version());
        audit.record(a.user().getUsername(), projectId, "PROJECT_DICTIONARY_RELEASE", v == null ? "none" : v);
        return java.util.Collections.singletonMap("version", v);
    }

    private void requireMappings() {
        if (!props.isMappingsEnabled()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,
                    "Concept mappings are switched off (medtraj.dictionary.mappings.enabled)");
        }
    }
}
