package uk.ac.kcl.medtraj.extraction.pipeline;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import uk.ac.kcl.medtraj.common.pipeline.ScopeSnapshot;
import uk.ac.kcl.medtraj.core.nlp.ConceptMatcher;
import uk.ac.kcl.medtraj.extraction.ExtractionProperties;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Caches each project's in-scope medication matcher. A cached scope is refreshed when an event
 * carries a newer scope version than the cached one, or after the TTL expires.
 */
@Slf4j
@Component
public class ScopeCache {

    private record Entry(int version, ConceptMatcher matcher, Instant fetchedAt) {
    }

    private final RestClient http;
    private final ExtractionProperties props;
    private final Map<String, Entry> cache = new ConcurrentHashMap<>();

    public ScopeCache(RestClient.Builder builder, ExtractionProperties props) {
        this.props = props;
        this.http = builder.clone().baseUrl(props.getApiBaseUrl()).build();
    }

    public ConceptMatcher get(String projectId, int minVersion) {
        Entry e = cache.get(projectId);
        Instant now = Instant.now();
        if (e != null && e.version() >= minVersion && e.fetchedAt().plus(props.getScopeTtl()).isAfter(now)) {
            return e.matcher();
        }
        ScopeSnapshot snapshot = http.get()
                .uri("/internal/projects/{id}/scope", projectId)
                .header("X-Service-Token", props.getServiceToken() == null ? "" : props.getServiceToken())
                .retrieve()
                .body(ScopeSnapshot.class);
        if (snapshot == null) throw new IllegalStateException("Empty scope response for project " + projectId);
        ConceptMatcher matcher = new ConceptMatcher(snapshot.concepts());
        cache.put(projectId, new Entry(snapshot.scopeVersion(), matcher, now));
        log.info("Loaded scope v{} for project {} ({} concepts)", snapshot.scopeVersion(), projectId,
                snapshot.concepts().size());
        return matcher;
    }
}
