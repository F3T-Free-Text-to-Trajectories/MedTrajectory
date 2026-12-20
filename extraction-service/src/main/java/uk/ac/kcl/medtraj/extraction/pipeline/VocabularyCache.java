package uk.ac.kcl.medtraj.extraction.pipeline;

import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import uk.ac.kcl.medtraj.common.pipeline.VocabularySnapshot;
import uk.ac.kcl.medtraj.core.nlp.Vocabulary;
import uk.ac.kcl.medtraj.extraction.ExtractionProperties;

import java.time.Instant;

/**
 * The deployment's side-effect and response vocabulary (docs/EDITABLE-CONCEPTS.md), fetched from the API and compiled
 * once per version. Refreshed when a note event carries a newer version, or after the scope TTL. An API without the
 * vocabulary endpoint (older than this service) gives the built-in vocabulary.
 */
@Slf4j
@Component
public class VocabularyCache {

    private record Entry(int version, Vocabulary vocabulary, Instant fetchedAt) {
    }

    private final RestClient http;
    private final ExtractionProperties props;
    private volatile Entry entry;

    public VocabularyCache(RestClient.Builder builder, ExtractionProperties props) {
        this.props = props;
        this.http = builder.clone().baseUrl(props.getApiBaseUrl()).build();
    }

    /** The vocabulary at {@code minVersion} or newer. */
    public Vocabulary get(int minVersion) {
        Entry e = entry;
        if (fresh(e, minVersion)) return e.vocabulary();
        synchronized (this) {
            e = entry;
            if (fresh(e, minVersion)) return e.vocabulary();
            entry = e = fetch();
            return e.vocabulary();
        }
    }

    /** The version a vocabulary records on notes: null for the built-in one. */
    public static Integer versionOf(Vocabulary v) {
        return Vocabulary.BUILT_IN_VERSION.equals(v.version()) ? null : Integer.valueOf(v.version());
    }

    private boolean fresh(Entry e, int minVersion) {
        return e != null && e.version() >= minVersion && e.fetchedAt().plus(props.getScopeTtl()).isAfter(Instant.now());
    }

    private Entry fetch() {
        VocabularySnapshot s;
        try {
            s = http.get().uri("/internal/vocabulary")
                    .header("X-Service-Token", props.getServiceToken() == null ? "" : props.getServiceToken())
                    .retrieve().body(VocabularySnapshot.class);
        } catch (HttpClientErrorException e) {
            if (e.getStatusCode() != HttpStatus.NOT_FOUND) throw e;
            log.warn("The API serves no vocabulary (older version): using the built-in side effects and responses");
            return new Entry(Integer.MAX_VALUE, Vocabulary.BUILT_IN, Instant.now());
        }
        if (s == null) throw new IllegalStateException("Empty vocabulary response");
        Vocabulary v = s.toVocabulary();
        log.info("Loaded vocabulary v{} ({} side-effect and {} response patterns)", s.version(),
                s.sideEffects().size(), s.responses().size());
        return new Entry(s.version(), v, Instant.now());
    }
}
