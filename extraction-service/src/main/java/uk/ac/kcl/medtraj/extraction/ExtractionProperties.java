package uk.ac.kcl.medtraj.extraction;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@Data
@ConfigurationProperties(prefix = "medtraj.extraction")
public class ExtractionProperties {

    public enum Mode {
        /** Transparent rule-based extractor only (default; no model required). */
        RULES,
        /** Large language model via an OpenAI-compatible endpoint, falling back to rules on error. */
        LLM,
        /** Rules for spans and doses, enriched with LLM judgements on context (response, certainty, side effects). */
        HYBRID
    }

    private Mode mode = Mode.RULES;

    /** Base URL of the API service, used to fetch project medication scopes. */
    private String apiBaseUrl = "http://localhost:8080";

    private String serviceToken;

    /** How long a cached project scope is trusted before re-fetching. */
    private Duration scopeTtl = Duration.ofMinutes(5);

    private Llm llm = new Llm();

    @Data
    public static class Llm {
        /** OpenAI-compatible base URL, e.g. http://ollama:11434/v1 or a vLLM endpoint. */
        private String baseUrl = "http://localhost:11434/v1";
        /** Open-weight model name, e.g. llama3.1:8b, qwen2.5:7b-instruct, mistral-nemo. */
        private String model = "llama3.1:8b";
        private String apiKey;
        private Duration timeout = Duration.ofSeconds(120);
        /** Notes longer than this are split into sentence-aligned chunks. */
        private int maxChars = 6000;
        private double temperature = 0.0;
        /** Ask the server for JSON output (supported by Ollama, vLLM and OpenAI). */
        private boolean jsonMode = true;
    }
}
