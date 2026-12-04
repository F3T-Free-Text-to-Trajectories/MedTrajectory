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
}
