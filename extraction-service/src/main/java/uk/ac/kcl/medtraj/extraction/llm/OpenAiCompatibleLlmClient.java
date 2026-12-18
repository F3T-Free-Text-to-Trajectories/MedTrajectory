package uk.ac.kcl.medtraj.extraction.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClientResponseException;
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
@Slf4j
@Component
public class OpenAiCompatibleLlmClient implements LlmClient {

    private final RestClient http;
    private final ExtractionProperties.Llm cfg;
    private final ObjectMapper mapper;
    private final LlmCallStats stats;
    /** Caps this replica's open LLM requests at its share of LLM_PARALLEL_REQUESTS. */
    private final java.util.concurrent.Semaphore slots;

    public OpenAiCompatibleLlmClient(RestClient.Builder builder, ExtractionProperties props, ObjectMapper mapper) {
        this.cfg = props.getLlm();
        this.mapper = mapper;
        this.stats = new LlmCallStats(60_000, cfg.getModel());
        this.slots = new java.util.concurrent.Semaphore(props.llmRequestsPerReplica(), true);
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

        try {
            slots.acquire();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for an LLM request slot", e);
        }
        long t0 = System.nanoTime();
        String response;
        try {
            response = http.post().uri("/chat/completions")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body.toString())
                    .retrieve()
                    .body(String.class);
        } catch (RestClientResponseException e) {
            stats.failure(ms(t0));
            // the server's own error message (e.g. unknown model, chat template, context length); never note text
            String detail = e.getResponseBodyAsString();
            throw new IllegalStateException("HTTP " + e.getStatusCode().value() + " from " + cfg.getBaseUrl()
                    + "/chat/completions: " + (detail.length() > 300 ? detail.substring(0, 300) + "…" : detail), e);
        } catch (RuntimeException e) {
            stats.failure(ms(t0));
            throw e;
        } finally {
            slots.release();
        }
        try {
            JsonNode res = mapper.readTree(response);
            JsonNode usage = res.path("usage");
            long took = ms(t0);
            stats.success(took, usage.path("prompt_tokens").asLong(-1), usage.path("completion_tokens").asLong(-1));
            log.debug("LLM call ok: model={} {} ms, prompt {} chars / {} tokens, completion {} tokens, finish={}",
                    res.path("model").asText(cfg.getModel()), took, systemPrompt.length() + userPrompt.length(),
                    usage.path("prompt_tokens").asText("?"), usage.path("completion_tokens").asText("?"),
                    res.path("choices").path(0).path("finish_reason").asText("?"));
            return res.path("choices").path(0).path("message").path("content").asText("");
        } catch (Exception e) {
            throw new IllegalStateException("Unexpected LLM response", e);
        }
    }

    /** Calls and tokens since start: ok, failed, prompt tokens, completion tokens. */
    public long[] totals() {
        return stats.totals();
    }

    private static long ms(long t0) {
        return (System.nanoTime() - t0) / 1_000_000;
    }

    @Override
    public String modelName() {
        return cfg.getModel();
    }
}
