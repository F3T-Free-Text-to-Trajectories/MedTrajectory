package uk.ac.kcl.medtraj.extraction;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** LLM_PARALLEL_REQUESTS raises LLM requests and note workers only; medSpaCy stays at EXTRACTION_CONCURRENCY. */
class ExtractionThreadsTest {

    static ExtractionProperties props(int concurrency, int replicas, int llm) {
        ExtractionProperties p = new ExtractionProperties();
        p.setConcurrency(concurrency);
        p.setReplicas(replicas);
        p.getLlm().setParallelRequests(llm);
        return p;
    }

    @Test
    void defaultsAreAsBefore() {
        ExtractionProperties p = new ExtractionProperties();
        assertThat(p.noteWorkersPerReplica()).isEqualTo(3);     // 2 replicas x 3 = 6 notes, as before
        assertThat(p.llmRequestsPerReplica()).isEqualTo(3);
    }

    @Test
    void thirtyLlmRequestsOverTwoReplicas() {
        ExtractionProperties p = props(3, 2, 30);
        assertThat(p.llmRequestsPerReplica()).isEqualTo(15);
        assertThat(p.noteWorkersPerReplica()).isEqualTo(15);
        assertThat(p.getConcurrency()).isEqualTo(3);              // medSpaCy calls per replica unchanged
    }

    @Test
    void sharesRoundUpAndNeverDropBelowTheConcurrency() {
        assertThat(props(3, 3, 31).llmRequestsPerReplica()).isEqualTo(11);
        assertThat(props(8, 2, 6).noteWorkersPerReplica()).isEqualTo(8);
        assertThat(props(3, 0, 6).llmRequestsPerReplica()).isEqualTo(6);
    }
}
