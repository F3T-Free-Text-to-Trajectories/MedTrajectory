package uk.ac.kcl.medtraj.api.ingest;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import uk.ac.kcl.medtraj.common.pipeline.PipelineEvent;
import uk.ac.kcl.medtraj.common.pipeline.Topics;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Tracks extraction progress reported by the workers through Kafka. Events are consumed in batches (up to Kafka's
 * max.poll.records, 500 by default) and applied as one counter update per job, so large imports do not build a
 * backlog of single-row updates; three consumers match the topic's three partitions.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PipelineEventListener {

    private final ObjectMapper mapper;
    private final JobService jobs;

    @KafkaListener(topics = Topics.PIPELINE_EVENTS, groupId = "api-service", batch = "true", concurrency = "3")
    public void onEvents(List<String> payloads) {
        Map<String, int[]> perJob = new LinkedHashMap<>();
        for (String payload : payloads) {
            try {
                PipelineEvent event = mapper.readValue(payload, PipelineEvent.class);
                if (event.jobId() == null) continue;
                int[] c = perJob.computeIfAbsent(event.jobId(), k -> new int[2]);
                if (event.status() == PipelineEvent.Status.EXTRACTED) c[0]++;
                else c[1]++;
            } catch (Exception e) {
                log.warn("Could not read pipeline event {}: {}", payload, e.getMessage());
            }
        }
        perJob.forEach((jobId, c) -> {
            try {
                jobs.addCounts(jobId, c[0], c[1]);
                jobs.completeIfDone(jobId);
            } catch (Exception e) {
                log.warn("Could not apply {} pipeline event(s) to job {}: {}", c[0] + c[1], jobId, e.getMessage());
            }
        });
    }
}
