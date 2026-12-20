package uk.ac.kcl.medtraj.extraction.medspacy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;
import uk.ac.kcl.medtraj.core.model.OntologyConcept;
import uk.ac.kcl.medtraj.extraction.ExtractionProperties;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

class HttpMedSpacyClientTest {

    private HttpServer server;

    @AfterEach
    void stop() {
        if (server != null) server.stop(0);
    }

    @Test
    void scopeKeyMatchesThePythonService() {
        String key = HttpMedSpacyClient.scopeKey(List.of(
                new OntologyConcept("b", "B", null, null, null, List.of("y", "x")),
                new OntologyConcept("a", "A", null, null, null, List.of())));
        assertThat(key).isEqualTo("1052e1d1d2cbba4fd158c0e04d128ffdce6842428ade6b2566598c65c6cfc7de"); // see medspacy-service/tests/test_app.py
    }

    @Test
    void sendsScopeOnceAndResendsAfterARestart() throws Exception {
        List<String> bodies = new ArrayList<>();
        AtomicBoolean restarted = new AtomicBoolean(false);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/extract", ex -> {
            String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            bodies.add(body);
            boolean forget = restarted.getAndSet(false);
            byte[] out;
            int status;
            if (!body.contains("\"concepts\"") && (forget || bodies.size() == 1)) {
                status = 409;
                out = "{\"detail\":\"unknown scope_key\"}".getBytes();
            } else {
                status = 200;
                out = ("{\"mentions\":[{\"concept_id\":\"olanzapine\",\"start\":8,\"end\":18,\"text\":\"olanzapine\","
                        + "\"sentence_start\":0,\"sentence_end\":19,\"section\":null,\"negated\":true,"
                        + "\"hypothetical\":false,\"historical\":false,\"family\":false,\"uncertain\":false}]}").getBytes();
            }
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(status, out.length);
            ex.getResponseBody().write(out);
            ex.close();
        });
        server.start();
        ExtractionProperties props = new ExtractionProperties();
        props.getMedspacy().setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
        HttpMedSpacyClient c = new HttpMedSpacyClient(RestClient.builder(), props, new ObjectMapper());
        List<OntologyConcept> scope = List.of(new OntologyConcept("olanzapine", "Olanzapine", null, null, null, List.of("Zyprexa")));

        List<MedSpacyHit> hits = c.extract("Denies  olanzapine.", scope);
        assertThat(hits).singleElement().satisfies(h -> {
            assertThat(h.negated()).isTrue();
            assertThat(h.start()).isEqualTo(8);
        });
        assertThat(bodies.get(0)).contains("\"concepts\"").contains("Zyprexa");

        c.extract("Denies  olanzapine.", scope);
        assertThat(bodies.get(1)).doesNotContain("\"concepts\"");

        restarted.set(true);
        assertThat(c.extract("Denies  olanzapine.", scope)).hasSize(1);
        assertThat(bodies.get(2)).doesNotContain("\"concepts\"");
        assertThat(bodies.get(3)).contains("\"concepts\"");
    }

    @Test
    void longNotesGetALongerTimeout() {
        uk.ac.kcl.medtraj.extraction.ExtractionProperties.Medspacy m = new uk.ac.kcl.medtraj.extraction.ExtractionProperties().getMedspacy();
        org.assertj.core.api.Assertions.assertThat(m.timeoutFor(5_000)).isEqualTo(java.time.Duration.ofSeconds(30));
        org.assertj.core.api.Assertions.assertThat(m.timeoutFor(120_000)).isEqualTo(java.time.Duration.ofSeconds(40));
        org.assertj.core.api.Assertions.assertThat(m.timeoutFor(400_000)).isEqualTo(java.time.Duration.ofSeconds(70));
        org.assertj.core.api.Assertions.assertThat(m.timeoutFor(2_013_579)).isEqualTo(java.time.Duration.ofSeconds(230));
        HttpMedSpacyClient c = new HttpMedSpacyClient(org.springframework.web.client.RestClient.builder(),
                new uk.ac.kcl.medtraj.extraction.ExtractionProperties(), new com.fasterxml.jackson.databind.ObjectMapper());
        org.assertj.core.api.Assertions.assertThat(c.clientFor(5_000)).isSameAs(c.clientFor(99_999)).isNotSameAs(c.clientFor(100_000));
    }

    /** A new vocabulary version is a new scope key, so the service gets the changed terms with the scope again. */
    @Test
    void aChangedVocabularyIsSentAgain() throws Exception {
        List<String> bodies = new ArrayList<>();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/extract", ex -> {
            bodies.add(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] out = "{\"mentions\":[]}".getBytes();
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(200, out.length);
            ex.getResponseBody().write(out);
            ex.close();
        });
        server.start();
        ExtractionProperties props = new ExtractionProperties();
        props.getMedspacy().setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
        HttpMedSpacyClient c = new HttpMedSpacyClient(RestClient.builder(), props, new ObjectMapper());
        List<OntologyConcept> scope = List.of(new OntologyConcept("olanzapine", "Olanzapine", null, null, null, List.of()));
        uk.ac.kcl.medtraj.core.nlp.Vocabulary v1 = uk.ac.kcl.medtraj.core.nlp.Vocabulary.of("1",
                uk.ac.kcl.medtraj.core.nlp.Vocabulary.builtInSideEffects(), uk.ac.kcl.medtraj.core.nlp.Vocabulary.builtInResponses());
        List<uk.ac.kcl.medtraj.core.nlp.Vocabulary.Term> more = new ArrayList<>(uk.ac.kcl.medtraj.core.nlp.Vocabulary.builtInSideEffects());
        more.add(new uk.ac.kcl.medtraj.core.nlp.Vocabulary.Term("Hiccups", "hiccups?"));
        uk.ac.kcl.medtraj.core.nlp.Vocabulary v2 = uk.ac.kcl.medtraj.core.nlp.Vocabulary.of("2", more,
                uk.ac.kcl.medtraj.core.nlp.Vocabulary.builtInResponses());

        c.analyse("On olanzapine.", scope, v1);
        c.analyse("On olanzapine.", scope, v1);
        c.analyse("On olanzapine.", scope, v2);
        assertThat(bodies.get(0)).contains("\"vocab\"").doesNotContain("Hiccups");
        assertThat(bodies.get(1)).doesNotContain("\"vocab\"");
        assertThat(bodies.get(2)).contains("\"vocab\"").contains("Hiccups");
        // the built-in vocabulary gives the same key as before this change, so a running service keeps its cache
        String key = new ObjectMapper().readTree(bodies.get(0)).path("scope_key").asText();
        c.analyse("On olanzapine.", scope);
        assertThat(new ObjectMapper().readTree(bodies.get(3)).path("scope_key").asText()).isEqualTo(key);
    }
}
