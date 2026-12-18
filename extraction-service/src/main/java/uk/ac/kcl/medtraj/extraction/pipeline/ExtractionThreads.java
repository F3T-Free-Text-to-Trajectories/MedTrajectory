package uk.ac.kcl.medtraj.extraction.pipeline;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import uk.ac.kcl.medtraj.extraction.ExtractionProperties;

/**
 * How many notes this replica extracts at once (the Kafka listener's concurrency). Raising LLM_PARALLEL_REQUESTS adds
 * note workers so more notes reach the LLM together; medSpaCy calls stay capped at EXTRACTION_CONCURRENCY and LLM
 * requests at this replica's share of LLM_PARALLEL_REQUESTS (see the clients).
 */
@Slf4j
@Component("extractionThreads")
public class ExtractionThreads {

    private final ExtractionProperties props;

    public ExtractionThreads(ExtractionProperties props) {
        this.props = props;
        log.info("Extraction threads per replica: {} notes at once, up to {} LLM requests (LLM_PARALLEL_REQUESTS {} over {} "
                        + "replicas), up to {} medSpaCy calls", props.noteWorkersPerReplica(), props.llmRequestsPerReplica(),
                props.getLlm().getParallelRequests(), props.getReplicas(), Math.max(1, props.getConcurrency()));
    }

    public String noteWorkers() {
        return String.valueOf(props.noteWorkersPerReplica());
    }
}
