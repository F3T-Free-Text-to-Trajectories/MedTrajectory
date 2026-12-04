package uk.ac.kcl.medtraj.extraction.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import uk.ac.kcl.medtraj.extraction.ExtractionProperties;

/**
 * Calls any OpenAI-compatible chat-completions endpoint (Ollama, vLLM, llama.cpp server, or a
 * hosted service). Open-weight models served inside the trusted research environment are the
 * intended deployment, so that no clinical text leaves the secure network.
 */
@Component
public class OpenAiCompatibleLlmClient implements LlmClient {

    private final RestClient http;
    private final ExtractionProperties.Llm cfg;
    private final ObjectMapper mapper;

    public OpenAiCompatibleLlmClient(RestClient.Builder builder, ExtractionProperties props, ObjectMapper mapper) {
        this.cfg = props.getLlm();
        this.mapper = mapper;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(10));
        factory.setReadTimeout(cfg.getTimeout());
        RestClient.Builder b = builder.clone().baseUrl(cfg.getBaseUrl()).requestFactory(factory);
        if (StringUtils.hasText(cfg.getApiKey())) {
            b = b.defaultHeader("Authorization", "Bearer " + cfg.getApiKey());
        }
        this.http = b.build();
    }

    @Override
    public String complete(String systemPrompt, String userPrompt) {
        ObjectNode body = mapper.createObjectNode();
        body.put("model", cfg.getModel());
        body.put("temperature", cfg.getTemperature());
        body.put("stream", false);
        if (cfg.isJsonMode()) body.putObject("response_format").put("type", "json_object");
        ArrayNode messages = body.putArray("messages");
        if (cfg.isSystemRole()) {
            messages.addObject().put("role", "system").put("content", systemPrompt);
            messages.addObject().put("role", "user").put("content", userPrompt);
        } else {
            messages.addObject().put("role", "user").put("content", systemPrompt + "\n\n" + userPrompt);
        }

        String response = http.post().uri("/chat/completions")
                .contentType(MediaType.APPLICATION_JSON)
                .body(body.toString())
                .retrieve()
                .body(String.class);
        try {
            JsonNode res = mapper.readTree(response);
            return res.path("choices").path(0).path("message").path("content").asText("");
        } catch (Exception e) {
            throw new IllegalStateException("Unexpected LLM response", e);
        }
    }

    @Override
    public String modelName() {
        return cfg.getModel();
    }
}
