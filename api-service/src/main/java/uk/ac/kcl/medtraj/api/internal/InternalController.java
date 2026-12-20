package uk.ac.kcl.medtraj.api.internal;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import uk.ac.kcl.medtraj.api.config.ApiProperties;
import uk.ac.kcl.medtraj.api.project.ProjectService;
import uk.ac.kcl.medtraj.common.pipeline.ScopeSnapshot;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * Service-to-service endpoints (not exposed through the frontend proxy). Callers authenticate
 * with the shared X-Service-Token.
 */
@RestController
@RequestMapping("/internal")
@RequiredArgsConstructor
public class InternalController {

    private final ProjectService projects;
    private final uk.ac.kcl.medtraj.api.vocabulary.VocabularyService vocabulary;
    private final ApiProperties props;

    @GetMapping("/projects/{projectId}/scope")
    public ScopeSnapshot scope(@PathVariable Long projectId,
                               @RequestHeader(value = "X-Service-Token", required = false) String token) {
        requireServiceToken(token);
        return new ScopeSnapshot(String.valueOf(projectId), projects.scopeVersion(projectId),
                projects.scopeConcepts(projectId), projects.extractionChoice(projectId));
    }

    /** The side-effect and response vocabulary the extractors match, with its version. */
    @GetMapping("/vocabulary")
    public uk.ac.kcl.medtraj.common.pipeline.VocabularySnapshot vocabulary(
            @RequestHeader(value = "X-Service-Token", required = false) String token) {
        requireServiceToken(token);
        return vocabulary.snapshot();
    }

    private void requireServiceToken(String token) {
        String expected = props.getSecurity().getServiceToken();
        if (expected == null || expected.isBlank() || token == null
                || !MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), token.getBytes(StandardCharsets.UTF_8))) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
    }
}
