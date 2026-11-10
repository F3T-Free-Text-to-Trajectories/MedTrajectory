package uk.ac.kcl.medtraj.api.ingest;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import uk.ac.kcl.medtraj.common.pipeline.PipelineEvent;
import uk.ac.kcl.medtraj.common.pipeline.Topics;

/** Tracks extraction progress reported by the workers through Kafka. */
@Slf4j
@Component
@RequiredArgsConstructor
public class PipelineEventListener {

    private final ObjectMapper mapper;
    private final JobService jobs;

    @KafkaListener(topics = Topics.PIPELINE_EVENTS, groupId = "api-service")
    public void onEvent(String payload) {
        try {
            PipelineEvent event = mapper.readValue(payload, PipelineEvent.class);
            jobs.onPipelineEvent(event);
            jobs.completeIfDone(event.jobId());
        } catch (Exception e) {
            log.warn("Could not apply pipeline event {}: {}", payload, e.getMessage());
        }
    }
}
