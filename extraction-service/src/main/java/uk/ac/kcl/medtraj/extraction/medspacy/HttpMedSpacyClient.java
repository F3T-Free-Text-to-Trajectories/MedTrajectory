package uk.ac.kcl.medtraj.extraction.medspacy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import uk.ac.kcl.medtraj.core.model.OntologyConcept;
import uk.ac.kcl.medtraj.extraction.ExtractionProperties;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Calls the medspacy-service. The project scope is sent only the first time a scope is seen (the service builds and
 * caches a pipeline for it under a hash of the scope); after a service restart it answers 409 and the scope is resent.
 */
@Component
public class HttpMedSpacyClient implements MedSpacyClient {

    private final RestClient http;
    private final ObjectMapper mapper;
    private final Set<String> sentScopes = ConcurrentHashMap.newKeySet();

    public HttpMedSpacyClient(RestClient.Builder builder, ExtractionProperties props, ObjectMapper mapper) {
        this.mapper = mapper;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(10));
        factory.setReadTimeout(props.getMedspacy().getTimeout());
        this.http = builder.clone().baseUrl(props.getMedspacy().getBaseUrl()).requestFactory(factory).build();
    }

    @Override
    public List<MedSpacyHit> extract(String text, Collection<OntologyConcept> scope) {
        String key = scopeKey(scope);
        boolean withScope = !sentScopes.contains(key);
        String response;
        try {
            response = post(text, scope, key, withScope);
        } catch (HttpClientErrorException e) {
            if (e.getStatusCode() != HttpStatus.CONFLICT || withScope) throw e;
            response = post(text, scope, key, true);
        }
        sentScopes.add(key);
        return parse(response, text);
    }

    private String post(String text, Collection<OntologyConcept> scope, String key, boolean withScope) {
        ObjectNode body = mapper.createObjectNode();
        body.put("scope_key", key);
        body.put("text", text);
        if (withScope) {
            ArrayNode concepts = body.putArray("concepts");
            for (OntologyConcept c : scope) {
                ObjectNode n = concepts.addObject().put("id", c.id()).put("name", c.name());
                ArrayNode syn = n.putArray("synonyms");
                c.synonyms().forEach(syn::add);
            }
        }
        return http.post().uri("/extract").contentType(MediaType.APPLICATION_JSON).body(body.toString())
                .retrieve().body(String.class);
    }

    private List<MedSpacyHit> parse(String response, String text) {
        try {
            JsonNode root = mapper.readTree(response);
            List<MedSpacyHit> out = new ArrayList<>();
            for (JsonNode m : root.path("mentions")) {
                out.add(new MedSpacyHit(m.path("concept_id").asText(),
                        utf16(text, m.path("start").asInt()), utf16(text, m.path("end").asInt()),
                        m.path("text").asText(),
                        utf16(text, m.path("sentence_start").asInt()), utf16(text, m.path("sentence_end").asInt()),
                        m.path("section").isNull() ? null : m.path("section").asText(null),
                        m.path("negated").asBoolean(), m.path("hypothetical").asBoolean(),
                        m.path("historical").asBoolean(), m.path("family").asBoolean(),
                        m.path("uncertain").asBoolean()));
            }
            return out;
        } catch (Exception e) {
            throw new IllegalStateException("Unexpected medspacy-service response", e);
        }
    }

    /** Python counts code points; Java strings count UTF-16 units (they differ only after emoji and similar). */
    static int utf16(String text, int codePoints) {
        int cps = text.codePointCount(0, text.length());
        return text.offsetByCodePoints(0, Math.max(0, Math.min(codePoints, cps)));
    }

    /** Same hash as {@code scope_key()} in medspacy-service/app.py. */
    static String scopeKey(Collection<OntologyConcept> scope) {
        try {
            MessageDigest h = MessageDigest.getInstance("SHA-256");
            for (OntologyConcept c : scope.stream().sorted(Comparator.comparing(OntologyConcept::id)).toList()) {
                String syn = String.join("\u0001", c.synonyms().stream().sorted().toList());
                h.update((c.id() + "\u0000" + c.name() + "\u0000" + syn + "\u0002").getBytes(StandardCharsets.UTF_8));
            }
            return HexFormat.of().formatHex(h.digest());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
