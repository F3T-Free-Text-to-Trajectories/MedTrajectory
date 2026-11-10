package uk.ac.kcl.medtraj.extraction.pipeline;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import uk.ac.kcl.medtraj.common.pipeline.DocumentIngestedEvent;
import uk.ac.kcl.medtraj.common.pipeline.PipelineEvent;
import uk.ac.kcl.medtraj.common.pipeline.Topics;
import uk.ac.kcl.medtraj.common.search.DocumentStore;
import uk.ac.kcl.medtraj.common.search.NoteDocument;
import uk.ac.kcl.medtraj.core.model.MedicationMention;
import uk.ac.kcl.medtraj.core.nlp.ConceptMatcher;
import uk.ac.kcl.medtraj.core.nlp.MedicationExtractor;

import java.time.Instant;
import java.util.List;

/**
 * Kafka worker: for each ingested note, loads it from OpenSearch, extracts in-scope medication
 * mentions, stores them, and reports the outcome on the pipeline-events topic.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ExtractionService {

    private final DocumentStore store;
    private final ScopeCache scopes;
    private final MedicationExtractor extractor;
    private final KafkaTemplate<String, String> kafka;
    private final ObjectMapper mapper;

    @KafkaListener(topics = Topics.DOCUMENTS_INGESTED, groupId = "extraction-service",
            concurrency = "${medtraj.extraction.concurrency:3}")
    public void onDocument(String payload) {
        DocumentIngestedEvent event;
        try {
            event = mapper.readValue(payload, DocumentIngestedEvent.class);
        } catch (JsonProcessingException e) {
            log.error("Discarding malformed event: {}", payload);
            return;
        }
        process(event);
    }

    public void process(DocumentIngestedEvent event) {
        try {
            NoteDocument note = store.getNote(event.docId());
            if (note == null || !event.projectId().equals(note.projectId())) {
                report(event, PipelineEvent.Status.FAILED, 0, "Note not found");
                return;
            }
            ConceptMatcher scope = scopes.get(event.projectId(), event.scopeVersion());
            List<MedicationMention> mentions = extractor.extract(note.toClinicalNote(), scope);
            store.replaceMentions(note, mentions);
            String extractorName = mentions.isEmpty() ? extractor.name() : mentions.get(0).extractor();
            store.markNote(note.docId(), NoteDocument.DONE, extractorName, mentions.size(), null);
            report(event, PipelineEvent.Status.EXTRACTED, mentions.size(), null);
        } catch (Exception e) {
            log.warn("Extraction failed for {}: {}", event.docId(), e.toString());
            try {
                store.markNote(event.docId(), NoteDocument.FAILED, extractor.name(), null, e.toString());
            } catch (Exception ignored) {
                // the note may not exist; the pipeline event below still records the failure
            }
            report(event, PipelineEvent.Status.FAILED, 0, e.toString());
        }
    }

    private void report(DocumentIngestedEvent event, PipelineEvent.Status status, int mentions, String error) {
        PipelineEvent pe = new PipelineEvent(event.jobId(), event.projectId(), event.docId(), status, mentions,
                extractor.name(), error, Instant.now());
        try {
            kafka.send(Topics.PIPELINE_EVENTS, event.jobId(), mapper.writeValueAsString(pe));
        } catch (JsonProcessingException e) {
            log.error("Could not serialise pipeline event", e);
        }
    }
}
