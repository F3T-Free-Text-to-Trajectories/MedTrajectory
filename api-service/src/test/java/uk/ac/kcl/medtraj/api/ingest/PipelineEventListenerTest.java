package uk.ac.kcl.medtraj.api.ingest;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import uk.ac.kcl.medtraj.common.pipeline.PipelineEvent;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class PipelineEventListenerTest {

    private final ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
    private final JobService jobs = mock(JobService.class);
    private final PipelineEventListener listener = new PipelineEventListener(mapper, jobs);

    private String event(String job, PipelineEvent.Status status) throws Exception {
        return mapper.writeValueAsString(new PipelineEvent(job, "1", "doc", status, 1, "rules-v1", null, Instant.now()));
    }

    @Test
    void aBatchBecomesOneUpdatePerJob() throws Exception {
        List<String> batch = new ArrayList<>();
        for (int i = 0; i < 480; i++) batch.add(event("big", PipelineEvent.Status.EXTRACTED));
        for (int i = 0; i < 20; i++) batch.add(event("big", PipelineEvent.Status.FAILED));
        batch.add(event("small", PipelineEvent.Status.EXTRACTED));
        batch.add("{not json");
        batch.add(mapper.writeValueAsString(new PipelineEvent(null, "1", "doc", PipelineEvent.Status.EXTRACTED, 0, "x", null, Instant.now())));

        listener.onEvents(batch);

        InOrder order = inOrder(jobs);
        order.verify(jobs).addCounts("big", 480, 20);
        order.verify(jobs).completeIfDone("big");
        verify(jobs).addCounts("small", 1, 0);
        verify(jobs).completeIfDone("small");
        verify(jobs, times(2)).addCounts(anyString(), anyInt(), anyInt());
    }

    @Test
    void aFailureForOneJobDoesNotStopTheOthers() throws Exception {
        doThrow(new IllegalStateException("db down")).when(jobs).addCounts(eq("a"), anyInt(), anyInt());
        listener.onEvents(List.of(event("a", PipelineEvent.Status.EXTRACTED), event("b", PipelineEvent.Status.EXTRACTED)));
        verify(jobs).addCounts("b", 1, 0);
        verify(jobs).completeIfDone("b");
    }
}
