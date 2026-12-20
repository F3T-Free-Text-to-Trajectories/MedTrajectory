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
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Calls the medspacy-service. The project scope is sent only the first time a scope is seen (the service builds and
 * caches a pipeline for it under a hash of the scope); after a service restart it answers 409 and the scope is resent.
 */
@Component
public class HttpMedSpacyClient implements MedSpacyClient {

    private final RestClient.Builder builder;
    private final ExtractionProperties.Medspacy props;
    private final ObjectMapper mapper;
    private final Set<String> sentScopes = ConcurrentHashMap.newKeySet();
    /** One client per timeout: notes are grouped by length in 100,000-character steps, so there are only a few. */
    private final Map<Duration, RestClient> clients = new ConcurrentHashMap<>();
    /** Caps this replica's medSpaCy calls at EXTRACTION_CONCURRENCY, however many notes it extracts at once. */
    private final java.util.concurrent.Semaphore slots;

    public HttpMedSpacyClient(RestClient.Builder builder, ExtractionProperties props, ObjectMapper mapper) {
        this.builder = builder.clone();
        this.props = props.getMedspacy();
        this.mapper = mapper;
        this.slots = new java.util.concurrent.Semaphore(Math.max(1, props.getConcurrency()), true);
    }

    /** The client for a note of this length: longer notes get a longer read timeout (see Medspacy#timeoutFor). */
    RestClient clientFor(int length) {
        return clients.computeIfAbsent(props.timeoutFor(length), t -> {
            SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
            factory.setConnectTimeout(Duration.ofSeconds(10));
            factory.setReadTimeout(t);
            return builder.clone().baseUrl(props.getBaseUrl()).requestFactory(factory).build();
        });
    }

    /**
     * The side-effect and response vocabulary in the service's format, with a hash of its content: sent with each scope
     * so medSpaCy matches the same terms, and part of the scope key so a changed vocabulary is sent again.
     */
    private record VocabPayload(Map<String, List<Map<String, String>>> body, String hash) {
        static VocabPayload of(uk.ac.kcl.medtraj.core.nlp.Vocabulary v) {
            Map<String, List<Map<String, String>>> body = Map.of(
                    "side_effects", v.sideEffects().entries().stream()
                            .map(e -> Map.of("value", e.value(), "regex", e.regex())).toList(),
                    "responses", v.responses().entries().stream()
                            .map(e -> Map.of("value", e.value().name(), "regex", e.regex())).toList());
            return new VocabPayload(body, sha256(body.get("side_effects").toString() + body.get("responses")).substring(0, 12));
        }
    }

    /** Built once per vocabulary version. */
    private final Map<String, VocabPayload> vocabPayloads = new java.util.concurrent.ConcurrentHashMap<>();

    @Override
    public List<MedSpacyHit> extract(String text, Collection<OntologyConcept> scope) {
        return analyse(text, scope).hits();
    }

    @Override
    public MedSpacyResult analyse(String text, Collection<OntologyConcept> scope) {
        return analyse(text, scope, uk.ac.kcl.medtraj.core.nlp.Vocabulary.BUILT_IN);
    }

    @Override
    public MedSpacyResult analyse(String text, Collection<OntologyConcept> scope, uk.ac.kcl.medtraj.core.nlp.Vocabulary vocabulary) {
        VocabPayload vocab = vocabPayloads.computeIfAbsent(vocabulary.version(), k -> VocabPayload.of(vocabulary));
        String key = scopeKey(scope) + ":" + vocab.hash();
        boolean withScope = !sentScopes.contains(key);
        String response;
        try {
            response = post(text, scope, key, withScope, vocab);
        } catch (HttpClientErrorException e) {
            if (e.getStatusCode() != HttpStatus.CONFLICT || withScope) throw e;
            response = post(text, scope, key, true, vocab);
        }
        sentScopes.add(key);
        return parseResult(response, text);
    }

    private String post(String text, Collection<OntologyConcept> scope, String key, boolean withScope, VocabPayload vocab) {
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
            body.set("vocab", mapper.valueToTree(vocab.body()));
        }
        try {
            slots.acquire();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for a medSpaCy slot", e);
        }
        try {
            return clientFor(text.length()).post().uri("/extract").contentType(MediaType.APPLICATION_JSON).body(body.toString())
                    .retrieve().body(String.class);
        } finally {
            slots.release();
        }
    }

    private MedSpacyResult parseResult(String response, String text) {
        try {
            JsonNode root = mapper.readTree(response);
            List<MedSpacyFinding> findings = null;
            if (root.has("findings") && root.get("findings").isArray()) {
                findings = new ArrayList<>();
                for (JsonNode f : root.get("findings")) {
                    findings.add(new MedSpacyFinding(f.path("kind").asText(), f.path("value").asText(),
                            utf16(text, f.path("start").asInt()), utf16(text, f.path("end").asInt()), f.path("text").asText(),
                            utf16(text, f.path("sentence_start").asInt()), utf16(text, f.path("sentence_end").asInt()),
                            f.path("section").isNull() ? null : f.path("section").asText(null),
                            f.path("negated").asBoolean(), f.path("hypothetical").asBoolean(), f.path("historical").asBoolean(),
                            f.path("family").asBoolean(), f.path("uncertain").asBoolean()));
                }
            }
            return new MedSpacyResult(parseHits(root, text), findings);
        } catch (Exception e) {
            throw new IllegalStateException("Unexpected medspacy-service response", e);
        }
    }

    private List<MedSpacyHit> parseHits(JsonNode root, String text) {
        try {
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
    private static String sha256(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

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
