package uk.ac.kcl.medtraj.api.config;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class KafkaTopicsConfigTest {

    @Test
    void notesQueueHasAPartitionForEachParallelLlmRequest() {
        assertThat(KafkaTopicsConfig.notesPartitions(6)).isEqualTo(6);
        assertThat(KafkaTopicsConfig.notesPartitions(2)).isEqualTo(6);
        assertThat(KafkaTopicsConfig.notesPartitions(30)).isEqualTo(30);
        assertThat(new KafkaTopicsConfig().documentsIngestedTopic(30).numPartitions()).isEqualTo(30);
    }
}
