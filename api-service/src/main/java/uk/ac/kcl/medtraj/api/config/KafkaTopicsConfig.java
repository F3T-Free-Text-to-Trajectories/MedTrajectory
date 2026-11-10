package uk.ac.kcl.medtraj.api.config;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import uk.ac.kcl.medtraj.common.pipeline.Topics;

/** Topics are created by the API on start-up (KafkaAdmin applies NewTopic beans). */
@Configuration
public class KafkaTopicsConfig {

    @Bean
    NewTopic documentsIngestedTopic() {
        return TopicBuilder.name(Topics.DOCUMENTS_INGESTED).partitions(6).replicas(1).build();
    }

    @Bean
    NewTopic pipelineEventsTopic() {
        return TopicBuilder.name(Topics.PIPELINE_EVENTS).partitions(3).replicas(1).build();
    }
}
