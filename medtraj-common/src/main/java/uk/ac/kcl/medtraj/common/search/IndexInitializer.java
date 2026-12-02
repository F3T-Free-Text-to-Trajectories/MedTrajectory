package uk.ac.kcl.medtraj.common.search;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;

import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * Creates the OpenSearch indices with explicit mappings on start-up, waiting for the cluster
 * to become reachable. Safe to run from several services at once.
 */
@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
@RequiredArgsConstructor
public class IndexInitializer implements ApplicationRunner {

    private static final int MAX_ATTEMPTS = 60;

    private final OpenSearchClient client;
    private final Indices indices;

    @Override
    public void run(ApplicationArguments args) throws Exception {
        ensureIndices();
    }

    public void ensureIndices() throws InterruptedException {
        Map<String, String> mappings = Map.of(
                indices.notes(), "opensearch/notes.json",
                indices.mentions(), "opensearch/mentions.json",
                indices.medications(), "opensearch/medications.json");
        for (int attempt = 1; ; attempt++) {
            try {
                for (Map.Entry<String, String> e : mappings.entrySet()) createIfMissing(e.getKey(), e.getValue());
                log.info("OpenSearch indices ready: {}", mappings.keySet());
                return;
            } catch (HttpClientErrorException e) {
                throw e;
            } catch (Exception e) {
                if (attempt >= MAX_ATTEMPTS) throw new IllegalStateException("OpenSearch not reachable", e);
                log.info("Waiting for OpenSearch ({}/{}): {}", attempt, MAX_ATTEMPTS, e.getMessage());
                Thread.sleep(5000);
            }
        }
    }

    private void createIfMissing(String index, String resource) throws Exception {
        String body = new ClassPathResource(resource).getContentAsString(StandardCharsets.UTF_8);
        if (client.exists(index)) {
            // Fields added in newer versions are additive, so the mapping of an existing index can be updated in place.
            client.put("/" + index + "/_mapping", client.readTree(body).get("mappings"));
            return;
        }
        try {
            client.put("/" + index, body);
            log.info("Created index {}", index);
        } catch (HttpClientErrorException.BadRequest e) {
            if (!e.getResponseBodyAsString().contains("resource_already_exists_exception")) throw e;
        }
    }
}
