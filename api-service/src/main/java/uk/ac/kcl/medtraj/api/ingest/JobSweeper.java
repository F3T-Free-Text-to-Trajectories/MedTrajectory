package uk.ac.kcl.medtraj.api.ingest;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Safety net for job completion. Jobs normally complete when the last progress event arrives; this re-checks
 * running jobs whose counters already cover every record, in case that check ran before the last note's status
 * was visible.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class JobSweeper {

    private final IngestionJobRepository repository;
    private final JobService jobs;

    @Scheduled(fixedDelayString = "${medtraj.api.ingest.sweep-ms:30000}", initialDelay = 30000)
    public void sweep() {
        try {
            for (IngestionJob j : repository.findByStatusAndPhaseIn(IngestionJob.Status.RUNNING,
                    List.of(IngestionJob.Phase.EXTRACTING, IngestionJob.Phase.INDEXING))) {
                if (j.getProcessed() + j.getFailed() >= j.getTotalRecords()) jobs.completeIfDone(j.getId());
            }
        } catch (Exception e) {
            log.warn("Job sweep failed: {}", e.getMessage());
        }
    }
}
