package uk.ac.kcl.medtraj.extraction.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;
import uk.ac.kcl.medtraj.extraction.ExtractionProperties;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/** What an OpenAI-compatible server such as vLLM receives from MedTrajectory. */
class OpenAiCompatibleLlmClientTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final AtomicReference<String> body = new AtomicReference<>();
    private final AtomicReference<String> auth = new AtomicReference<>();
    private final AtomicReference<String> path = new AtomicReference<>();
    private HttpServer server;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            path.set(ex.getRequestURI().getPath());
            auth.set(ex.getRequestHeaders().getFirst("Authorization"));
            body.set(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] out = "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"{\\\"medications\\\": []}\"}}]}"
                    .getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(200, out.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(out);
            }
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private OpenAiCompatibleLlmClient client(boolean systemRole, String apiKey) {
        ExtractionProperties props = new ExtractionProperties();
        props.getLlm().setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/v1");
        props.getLlm().setModel("google/medgemma-27b-text-it");
        props.getLlm().setSystemRole(systemRole);
        props.getLlm().setApiKey(apiKey);
        return new OpenAiCompatibleLlmClient(RestClient.builder(), props, mapper);
    }

    @Test
    void sendsAVllmCompatibleChatRequest() throws Exception {
        String reply = client(true, "secret-key").complete("You extract medications.", "Note: started olanzapine.");
        assertThat(reply).isEqualTo("{\"medications\": []}");
        assertThat(path.get()).isEqualTo("/v1/chat/completions");
        assertThat(auth.get()).isEqualTo("Bearer secret-key");
        JsonNode b = mapper.readTree(body.get());
        assertThat(b.path("model").asText()).isEqualTo("google/medgemma-27b-text-it");
        assertThat(b.path("temperature").asDouble()).isZero();
        assertThat(b.path("response_format").path("type").asText()).isEqualTo("json_object");
        assertThat(b.path("messages")).hasSize(2);
        assertThat(b.path("messages").path(0).path("role").asText()).isEqualTo("system");
    }

    @Test
    void foldsInstructionsIntoTheUserMessageWhenTheTemplateHasNoSystemRole() throws Exception {
        client(false, null).complete("You extract medications.", "Note: started olanzapine.");
        JsonNode m = mapper.readTree(body.get()).path("messages");
        assertThat(m).hasSize(1);
        assertThat(m.path(0).path("role").asText()).isEqualTo("user");
        assertThat(m.path(0).path("content").asText()).startsWith("You extract medications.").endsWith("started olanzapine.");
        assertThat(auth.get()).isNull();
    }

    @Test
    void reportsTheServersOwnErrorMessage() {
        server.removeContext("/");
        server.createContext("/", ex -> {
            byte[] out = "{\"object\":\"error\",\"message\":\"The model `wrong-model` does not exist.\"}".getBytes();
            ex.sendResponseHeaders(404, out.length);
            try (OutputStream os = ex.getResponseBody()) { os.write(out); }
        });
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> client(true, null).complete("s", "u"))
                .hasMessageContaining("HTTP 404").hasMessageContaining("does not exist");
    }

    @Test
    void startupCheckToleratesAWrongModelAndAnUnreachableServer() {
        server.removeContext("/");
        server.createContext("/", ex -> {
            byte[] out = "{\"data\":[{\"id\":\"/models/medgemma-27b-text-it\"}]}".getBytes();
            ex.sendResponseHeaders(200, out.length);
            try (OutputStream os = ex.getResponseBody()) { os.write(out); }
        });
        ExtractionProperties props = new ExtractionProperties();
        props.setMode(ExtractionProperties.Mode.HYBRID);
        props.getLlm().setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/v1");
        props.getLlm().setModel("google/medgemma-27b-text-it");
        new LlmStartupCheck(props, RestClient.builder(), mapper).check();   // logs the served ids, does not throw
        props.getLlm().setBaseUrl("http://127.0.0.1:1/v1");
        new LlmStartupCheck(props, RestClient.builder(), mapper).check();   // logs "not reachable", does not throw
    }

    @Test
    void neverMoreLlmRequestsOpenThanThisReplicasShare() throws Exception {
        java.util.concurrent.atomic.AtomicInteger open = new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.atomic.AtomicInteger most = new java.util.concurrent.atomic.AtomicInteger();
        HttpServer slow = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        slow.setExecutor(java.util.concurrent.Executors.newFixedThreadPool(8));
        slow.createContext("/", ex -> {
            most.accumulateAndGet(open.incrementAndGet(), Math::max);
            try {
                Thread.sleep(150);
            } catch (InterruptedException ignored) {
            }
            open.decrementAndGet();
            byte[] b = "{\"choices\":[{\"message\":{\"content\":\"{}\"}}]}".getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(200, b.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(b);
            }
        });
        slow.start();
        try {
            ExtractionProperties p = new ExtractionProperties();
            p.getLlm().setBaseUrl("http://127.0.0.1:" + slow.getAddress().getPort());
            p.getLlm().setParallelRequests(4);
            p.setReplicas(2);                                   // this replica's share: 2
            OpenAiCompatibleLlmClient c = new OpenAiCompatibleLlmClient(RestClient.builder(), p, new ObjectMapper());
            java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(6);
            java.util.List<java.util.concurrent.Future<String>> fs = new java.util.ArrayList<>();
            for (int i = 0; i < 6; i++) fs.add(pool.submit(() -> c.complete("s", "u")));
            for (java.util.concurrent.Future<String> f : fs) f.get();
            pool.shutdown();
            assertThat(most.get()).isEqualTo(2);
        } finally {
            slow.stop(0);
        }
    }
}
