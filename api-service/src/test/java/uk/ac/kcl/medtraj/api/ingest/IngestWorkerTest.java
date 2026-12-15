package uk.ac.kcl.medtraj.api.ingest;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import uk.ac.kcl.medtraj.api.config.ApiProperties;
import uk.ac.kcl.medtraj.api.datasource.DataSourceService;
import uk.ac.kcl.medtraj.api.ingest.IngestionJob.Phase;
import uk.ac.kcl.medtraj.api.ontology.OntologyService;
import uk.ac.kcl.medtraj.api.project.ProjectService;
import uk.ac.kcl.medtraj.common.search.DocumentStore;
import uk.ac.kcl.medtraj.common.search.Indices;
import uk.ac.kcl.medtraj.common.search.MedicationDocument;
import uk.ac.kcl.medtraj.common.search.NoteDocument;
import uk.ac.kcl.medtraj.common.search.OpenSearchClient;
import uk.ac.kcl.medtraj.core.nlp.ConceptMatcher;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SuppressWarnings("unchecked")
class IngestWorkerTest {

    private final JobService jobs = mock(JobService.class);
    private final DocumentStore store = mock(DocumentStore.class);
    private final PipelinePublisher publisher = mock(PipelinePublisher.class);
    private final OntologyService ontology = mock(OntologyService.class);
    private final ProjectService projects = mock(ProjectService.class);
    private IngestWorker worker;

    @BeforeEach
    void setUp() {
        worker = new IngestWorker(jobs, store, publisher, ontology, mock(OpenSearchClient.class), mock(Indices.class),
                new ApiProperties(), mock(DataSourceService.class), projects);
        when(store.indexNotes(anyList())).thenReturn(List.of());
        when(store.indexMedications(anyList())).thenReturn(List.of());
        when(publisher.publish(anyString(), anyString(), anyInt(), anyList())).thenReturn(0);
        when(store.deleteNotesNotFromJob("7", "job")).thenReturn(3L);
        when(store.deleteMedicationsNotFromJob("7", "job")).thenReturn(2L);
        when(ontology.fullMatcher()).thenReturn(new ConceptMatcher(List.of()));
    }

    private static Path csv(String content) throws Exception {
        Path p = Files.createTempFile("ingest-test-", ".csv");
        Files.writeString(p, content);
        return p;
    }

    @Test
    void notesUseTheSourceIdScopedToTheProjectAndReplaceRemovesTheRest() throws Exception {
        worker.processNotes("job", csv("""
                cn_doc_id,brcid,date,text
                1001_1,P1,2021-03-04,Started olanzapine.
                1002_1,P2,04/05/2021,Clozapine titration.
                """), 7L, 1, ImportMode.REPLACE);

        ArgumentCaptor<List<NoteDocument>> notes = ArgumentCaptor.forClass(List.class);
        verify(store).indexNotes(notes.capture());
        assertThat(notes.getValue()).extracting(NoteDocument::docId).containsExactly("7:1001_1", "7:1002_1");
        assertThat(notes.getValue()).extracting(NoteDocument::sourceId).containsExactly("1001_1", "1002_1");
        verify(store).deleteNotesNotFromJob("7", "job");
        verify(jobs).finishSubmission(eq("job"), eq(2), eq(0), eq(0), contains("3 previous note(s)"), eq(Phase.EXTRACTING));
    }

    @Test
    void appendKeepsExistingNotes() throws Exception {
        worker.processNotes("job", csv("note_id,patient_id,date,text\nA1,P1,2021-03-04,Text\n"), 7L, 1, ImportMode.APPEND);
        verify(store, never()).deleteNotesNotFromJob(anyString(), anyString());
    }

    @Test
    void replaceWithNoValidRowsKeepsExistingData() throws Exception {
        worker.processNotes("job", csv("note_id,patient_id,date,text\n,P1,2021-03-04,Text\nbad id,P1,2021-03-04,Text\n"),
                7L, 1, ImportMode.REPLACE);
        verify(store, never()).deleteNotesNotFromJob(anyString(), anyString());
        ArgumentCaptor<String> msg = ArgumentCaptor.forClass(String.class);
        verify(jobs).finishSubmission(eq("job"), eq(0), eq(2), eq(0), msg.capture(), any());
        assertThat(msg.getValue()).contains("existing notes were kept").contains("missing note_id")
                .contains("may only contain letters");
    }

    @Test
    void missingIdColumnFailsTheJobWithoutTouchingData() throws Exception {
        worker.processNotes("job", csv("patient_id,date,text\nP1,2021-03-04,Text\n"), 7L, 1, ImportMode.REPLACE);
        verify(jobs).fail(eq("job"), contains("Missing required column 'note_id'"));
        verify(store, never()).indexNotes(anyList());
        verify(store, never()).deleteNotesNotFromJob(anyString(), anyString());
    }

    @Test
    void medicationRecordsNeedARecordIdAndReplaceOnlyTouchesMedications() throws Exception {
        worker.processMedications("job", csv("record_id,patient_id,medication,date\nRX-9,P1,Olanzapine 10mg,2021-03-04\n"),
                7L, ImportMode.REPLACE);
        ArgumentCaptor<List<MedicationDocument>> meds = ArgumentCaptor.forClass(List.class);
        verify(store).indexMedications(meds.capture());
        assertThat(meds.getValue().get(0).recordId()).isEqualTo("7:RX-9");
        assertThat(meds.getValue().get(0).sourceId()).isEqualTo("RX-9");
        verify(store).deleteMedicationsNotFromJob("7", "job");
        verify(store, never()).deleteNotesNotFromJob(anyString(), anyString());
    }

    @Test
    void cancellingStopsReadingKeepsExistingNotesAndCancelsTheQueuedOnes() throws Exception {
        ApiProperties props = new ApiProperties();
        props.getIngest().setBatchSize(1);
        IngestWorker small = new IngestWorker(jobs, store, publisher, ontology, mock(OpenSearchClient.class), mock(Indices.class),
                props, mock(DataSourceService.class), projects);
        // the cancel arrives while the first batch is being queued
        when(jobs.status("job")).thenReturn(IngestionJob.Status.RUNNING, IngestionJob.Status.CANCELLED);
        small.processNotes("job", csv("""
                note_id,patient_id,date,text
                A1,P1,2021-03-04,One
                A2,P1,2021-03-05,Two
                A3,P1,2021-03-06,Three
                """), 7L, 1, ImportMode.REPLACE);

        verify(store, org.mockito.Mockito.times(1)).indexNotes(anyList());
        verify(jobs, org.mockito.Mockito.atLeastOnce()).cancelNotes(IngestionJob.Type.NOTES, 7L, "job");
        verify(store, never()).deleteNotesNotFromJob(anyString(), anyString());
        verify(jobs, never()).finishSubmission(anyString(), anyInt(), anyInt(), anyInt(), anyString(), any());
    }

    @Test
    void aNoteThatCannotBeQueuedIsMarkedFailedSoTheJobCanStillComplete() throws Exception {
        when(publisher.publishFailures(anyString(), anyString(), anyInt(), anyList())).thenReturn(List.of("7:A2"));
        worker.processNotes("job", csv("note_id,patient_id,date,text\nA1,P1,2021-03-04,One\nA2,P1,2021-03-05,Two\n"),
                7L, 1, ImportMode.APPEND);
        verify(store).markNote(eq("7:A2"), eq(NoteDocument.FAILED), any(), any(), anyString());
        verify(jobs).addFailed("job", 1);
    }

    @Test
    void reprocessingForRetrySelectsOnlyFallbackAndFailedNotes() {
        OpenSearchClient client = mock(OpenSearchClient.class);
        Indices indices = mock(Indices.class);
        when(indices.notes()).thenReturn("notes");
        IngestWorker w = new IngestWorker(jobs, store, publisher, ontology, client, indices, new ApiProperties(),
                mock(DataSourceService.class), projects);
        w.reprocess("job", 7L, 1, true);
        com.fasterxml.jackson.databind.node.ObjectNode expected = DocumentStore.notesToRetry("7");
        verify(store).markPending(expected, "job");
        verify(store, never()).markAllPending(anyString(), anyString());
        verify(client).scan(eq("notes"), eq(expected), anyList(), anyList(), anyInt(), any());
        // the project's notes whose extractor is marked as a fallback, or whose extraction failed
        assertThat(expected.toString()).contains("\"projectId\":\"7\"")
                .contains("{\"wildcard\":{\"extractor\":{\"value\":\"*-fallback)*\"}}}")
                .contains("{\"term\":{\"extractionStatus\":\"FAILED\"}}")
                .contains("\"minimum_should_match\":1");
    }

    @Test
    void reprocessingAllNotesSelectsTheWholeProject() {
        OpenSearchClient client = mock(OpenSearchClient.class);
        Indices indices = mock(Indices.class);
        when(indices.notes()).thenReturn("notes");
        IngestWorker w = new IngestWorker(jobs, store, publisher, ontology, client, indices, new ApiProperties(),
                mock(DataSourceService.class), projects);
        w.reprocess("job", 7L, 1, false);
        com.fasterxml.jackson.databind.node.ObjectNode all = uk.ac.kcl.medtraj.common.search.Queries.project("7").build();
        verify(store).markPending(all, "job");
        verify(client).scan(eq("notes"), eq(all), anyList(), anyList(), anyInt(), any());
    }
}
