package uk.ac.kcl.medtraj.api.ingest;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import uk.ac.kcl.medtraj.api.ingest.IngestionJob.Phase;
import uk.ac.kcl.medtraj.api.ingest.IngestionJob.Status;
import uk.ac.kcl.medtraj.api.project.ProjectRepository;
import uk.ac.kcl.medtraj.common.search.DocumentStore;
import uk.ac.kcl.medtraj.common.search.NoteDocument;

import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class JobServiceTest {

    private final IngestionJobRepository repo = mock(IngestionJobRepository.class);
    private final DocumentStore store = mock(DocumentStore.class);
    private final JobService jobs = new JobService(repo, mock(ProjectRepository.class), store);
    private IngestionJob job;

    @BeforeEach
    void setUp() {
        job = new IngestionJob();
        job.setProjectId(7L);
        job.setType(IngestionJob.Type.NOTES);
        job.setStatus(Status.RUNNING);
        job.setPhase(Phase.EXTRACTING);
        job.setTotalRecords(3);
        when(repo.findById(job.getId())).thenReturn(Optional.of(job));
    }

    @Test
    void countersAheadOfTheNotesDoNotCompleteTheJob() {
        job.setProcessed(3);   // e.g. one note delivered twice
        when(store.jobNoteStatusCounts("7", job.getId())).thenReturn(Map.of(NoteDocument.DONE, 2L, NoteDocument.PENDING, 1L));
        assertThat(jobs.completeIfDone(job.getId())).isFalse();
        assertThat(job.getStatus()).isEqualTo(Status.RUNNING);

        when(store.jobNoteStatusCounts("7", job.getId())).thenReturn(Map.of(NoteDocument.DONE, 3L));
        assertThat(jobs.completeIfDone(job.getId())).isTrue();
        assertThat(job.getStatus()).isEqualTo(Status.COMPLETED);
    }

    @Test
    void medicationJobsCompleteOnCountsAlone() {
        job.setType(IngestionJob.Type.MEDICATIONS);
        job.setPhase(Phase.INDEXING);
        job.setProcessed(3);
        assertThat(jobs.completeIfDone(job.getId())).isTrue();
        verify(store, never()).jobNoteStatusCounts(anyString(), anyString());
    }

    @Test
    void aPausedJobHoldsItsNotesAndDoesNotComplete() {
        jobs.pause(7L, job.getId(), "ann");
        assertThat(job.getStatus()).isEqualTo(Status.PAUSED);
        jobs.holdNotes(IngestionJob.Type.NOTES, 7L, job.getId());
        verify(store).setJobNoteStatus("7", job.getId(), NoteDocument.PENDING, NoteDocument.PAUSED);
        job.setProcessed(3);
        assertThat(jobs.completeIfDone(job.getId())).isFalse();

        jobs.resume(7L, job.getId(), "ann");
        assertThat(job.getStatus()).isEqualTo(Status.RUNNING);
        assertThat(job.getMessage()).contains("Paused by ann.").contains("Resumed by ann.");
    }

    @Test
    void cancelFinishesTheJobAndMarksWaitingAndPausedNotes() {
        when(store.setJobNoteStatus("7", job.getId(), NoteDocument.PENDING, NoteDocument.CANCELLED)).thenReturn(2L);
        when(store.setJobNoteStatus("7", job.getId(), NoteDocument.PAUSED, NoteDocument.CANCELLED)).thenReturn(1L);
        jobs.cancel(7L, job.getId(), "ann");
        assertThat(job.getStatus()).isEqualTo(Status.CANCELLED);
        assertThat(job.isFinished()).isTrue();
        assertThat(jobs.cancelNotes(IngestionJob.Type.NOTES, 7L, job.getId())).isEqualTo(3);
        assertThat(jobs.completeIfDone(job.getId())).isFalse();
        assertThatThrownBy(() -> jobs.cancel(7L, job.getId(), "ann")).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> jobs.pause(7L, job.getId(), "ann")).isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void startPhaseDoesNotUndoAPauseOrCancel() {
        job.setStatus(Status.PAUSED);
        jobs.startPhase(job.getId(), Phase.INDEXING);
        assertThat(job.getStatus()).isEqualTo(Status.PAUSED);
        job.setStatus(Status.CANCELLED);
        job.setPhase(Phase.DONE);
        jobs.startPhase(job.getId(), Phase.EXTRACTING);
        assertThat(job.getPhase()).isEqualTo(Phase.DONE);
    }

    @Test
    void anotherProjectsJobIsNotFound() {
        assertThatThrownBy(() -> jobs.cancel(8L, job.getId(), "ann")).isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void aJobStillReadingOrQueueingNeverCompletesHoweverFarTheCountsHaveGot() {
        // a re-run while it is still queueing: the total is not known yet, and the first results are already in
        job.setType(IngestionJob.Type.REPROCESS);
        job.setPhase(Phase.QUEUEING);
        job.setTotalRecords(0);
        job.setProcessed(1);
        when(store.jobNoteStatusCounts("7", job.getId())).thenReturn(Map.of(NoteDocument.DONE, 1L));
        assertThat(jobs.completeIfDone(job.getId())).isFalse();
        // nor in the medication import's final phase, nor while a notes file is still being read
        job.setPhase(Phase.INDEXING);
        assertThat(jobs.completeIfDone(job.getId())).isFalse();
        job.setType(IngestionJob.Type.NOTES);
        job.setPhase(Phase.PARSING);
        assertThat(jobs.completeIfDone(job.getId())).isFalse();
        assertThat(job.getStatus()).isEqualTo(Status.RUNNING);
    }
}
