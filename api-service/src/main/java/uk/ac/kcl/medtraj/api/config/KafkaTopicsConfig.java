package uk.ac.kcl.medtraj.api.config;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import uk.ac.kcl.medtraj.common.pipeline.Topics;

/** Topics are created by the API on start-up (KafkaAdmin applies NewTopic beans). */
@Configuration
public class KafkaTopicsConfig {

    /**
     * The notes queue: one partition per note that can be extracted at once. At least 6, and at least
     * LLM_PARALLEL_REQUESTS, so raising that setting lets enough notes reach the LLM at the same time. KafkaAdmin adds
     * partitions to an existing topic on start-up; it never removes them.
     */
    @Bean
    NewTopic documentsIngestedTopic(@Value("${medtraj.llm-parallel-requests:6}") int llmParallelRequests) {
        return TopicBuilder.name(Topics.DOCUMENTS_INGESTED).partitions(notesPartitions(llmParallelRequests)).replicas(1).build();
    }

    static int notesPartitions(int llmParallelRequests) {
        return Math.max(6, llmParallelRequests);
    }

    @Bean
    NewTopic pipelineEventsTopic() {
        return TopicBuilder.name(Topics.PIPELINE_EVENTS).partitions(3).replicas(1).build();
    }
}
