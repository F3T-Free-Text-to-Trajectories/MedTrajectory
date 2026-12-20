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
        HYBRID,
        /**
         * medSpaCy (TargetMatcher, ConText, Sectionizer) via the medspacy-service decides which mentions count and
         * their certainty; the rules add doses, actions, response and side effects for the same mentions.
         */
        MEDSPACY
    }

    private Mode mode = Mode.MEDSPACY;

    /** What HYBRID combines with the LLM: the rules alone, or medSpaCy for context plus the rules. */
    public enum HybridBase { RULES, MEDSPACY }

    private HybridBase hybridBase = HybridBase.RULES;

    /** Base URL of the API service, used to fetch project medication scopes. */
    private String apiBaseUrl = "http://localhost:8080";

    private String serviceToken;

    /** How long a cached project scope is trusted before re-fetching. */
    private Duration scopeTtl = Duration.ofMinutes(5);

    private Llm llm = new Llm();

    /** Notes each replica extracts at once (EXTRACTION_CONCURRENCY); also how many medSpaCy calls it makes at once. */
    private int concurrency = 3;

    /** How many extraction-service replicas run (EXTRACTION_REPLICAS), to share LLM_PARALLEL_REQUESTS between them. */
    private int replicas = 2;

    /** LLM requests this replica may have open at once: its share of LLM_PARALLEL_REQUESTS, rounded up. */
    public int llmRequestsPerReplica() {
        int r = Math.max(1, replicas);
        return Math.max(1, (llm.getParallelRequests() + r - 1) / r);
    }

    /**
     * Notes this replica works on at once: enough for its LLM share, and never fewer than {@link #concurrency}.
     * Raising LLM_PARALLEL_REQUESTS adds note workers, but medSpaCy calls stay capped at {@link #concurrency}.
     */
    public int noteWorkersPerReplica() {
        return Math.max(Math.max(1, concurrency), llmRequestsPerReplica());
    }

    private Medspacy medspacy = new Medspacy();

    @Data
    public static class Medspacy {
        /** Base URL of the medspacy-service, e.g. http://medspacy-service:8090 */
        private String baseUrl = "http://localhost:8090";
        /** How long to wait for a note of up to 100,000 characters. */
        private Duration timeout = Duration.ofSeconds(30);
        /** Added for each further 100,000 characters: long notes take longer (a 2,000,000-character note: 230 s). */
        private Duration timeoutPer100kChars = Duration.ofSeconds(10);

        /** The timeout for a note of this many characters: timeout + timeoutPer100kChars x (length / 100,000). */
        public Duration timeoutFor(int length) {
            return timeout.plus(timeoutPer100kChars.multipliedBy(Math.max(0, length) / 100_000));
        }
    }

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
        /**
         * Send the instructions as a system message. Turn off for chat templates without a system role (some Gemma
         * templates reject it); the instructions are then sent at the start of the user message instead.
         */
        private boolean systemRole = true;
        /**
         * LLM requests open at once across all extraction replicas (LLM_PARALLEL_REQUESTS). Each replica takes an
         * equal share; the notes queue gets at least this many partitions so enough notes can be extracted at once.
         */
        private int parallelRequests = 6;
    }
}
