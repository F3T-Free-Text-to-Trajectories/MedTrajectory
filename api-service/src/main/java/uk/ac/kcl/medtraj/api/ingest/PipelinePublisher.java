package uk.ac.kcl.medtraj.api.ingest;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.stereotype.Component;
import uk.ac.kcl.medtraj.common.pipeline.DocumentIngestedEvent;
import uk.ac.kcl.medtraj.common.pipeline.Topics;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/** Publishes "document ingested" events that drive the extraction workers. */
@Component
@RequiredArgsConstructor
public class PipelinePublisher {

    private final KafkaTemplate<String, String> kafka;
    private final ObjectMapper mapper;
    private final uk.ac.kcl.medtraj.api.vocabulary.VocabularyService vocabulary;

    public record Queued(String docId, String patientId) {
    }

    /**
     * Publishes one event per document and waits for broker acknowledgement.
     *
     * @return number of events that could not be published
     */
    public int publish(String jobId, String projectId, int scopeVersion, List<Queued> docs) {
        return publishFailures(jobId, projectId, scopeVersion, docs).size();
    }

    /** As {@link #publish}, returning the ids of the documents that could not be queued. */
    public List<String> publishFailures(String jobId, String projectId, int scopeVersion, List<Queued> docs) {
        List<CompletableFuture<SendResult<String, String>>> futures = new ArrayList<>();
        int vocabularyVersion = vocabulary.version();
        for (Queued d : docs) {
            String payload = toJson(new DocumentIngestedEvent(jobId, projectId, d.docId(), scopeVersion, vocabularyVersion));
            futures.add(kafka.send(Topics.DOCUMENTS_INGESTED, d.patientId(), payload));
        }
        List<String> failed = new ArrayList<>();
        for (int i = 0; i < futures.size(); i++) {
            try {
                futures.get(i).join();
            } catch (Exception e) {
                failed.add(docs.get(i).docId());
            }
        }
        return failed;
    }

    private String toJson(Object o) {
        try {
            return mapper.writeValueAsString(o);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
