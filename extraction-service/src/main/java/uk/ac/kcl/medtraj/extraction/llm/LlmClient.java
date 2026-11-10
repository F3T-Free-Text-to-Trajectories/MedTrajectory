package uk.ac.kcl.medtraj.extraction.llm;

/** Minimal chat-completion abstraction so that the extractor can be tested without a model server. */
@FunctionalInterface
public interface LlmClient {

    /**
     * @return the assistant message content (expected to be a JSON object)
     */
    String complete(String systemPrompt, String userPrompt);

    default String modelName() {
        return "llm";
    }
}
