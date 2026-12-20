package uk.ac.kcl.medtraj.extraction.pipeline;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.web.client.ResourceAccessException;
import uk.ac.kcl.medtraj.common.pipeline.DocumentIngestedEvent;
import uk.ac.kcl.medtraj.common.pipeline.Topics;
import uk.ac.kcl.medtraj.common.search.DocumentStore;
import uk.ac.kcl.medtraj.common.search.NoteDocument;
import uk.ac.kcl.medtraj.core.model.DrugClasses;
import uk.ac.kcl.medtraj.core.model.OntologyConcept;
import uk.ac.kcl.medtraj.core.nlp.ConceptMatcher;
import uk.ac.kcl.medtraj.core.nlp.RuleBasedMedicationExtractor;

import java.net.UnknownHostException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.*;

class ExtractionServiceTest {

    private final DocumentStore store = mock(DocumentStore.class);
    private final ScopeCache scopes = mock(ScopeCache.class);
    private final VocabularyCache vocabularies = mock(VocabularyCache.class);
    @SuppressWarnings("unchecked")
    private final KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
    private final ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
    private final List<Long> sleeps = new ArrayList<>();
    private ExtractionService service;

    private static final DocumentIngestedEvent EVENT = new DocumentIngestedEvent("job", "1", "doc", 1);
    private static final ScopeCache.ProjectScope SCOPE = new ScopeCache.ProjectScope(new ConceptMatcher(List.of(
            new OntologyConcept("olanzapine", "Olanzapine", DrugClasses.ANTIPSYCHOTIC, null, null, List.of()))),
            uk.ac.kcl.medtraj.common.pipeline.ExtractionChoice.DEFAULT);

    @BeforeEach
    void setUp() {
        service = new ExtractionService(store, scopes, vocabularies, new uk.ac.kcl.medtraj.extraction.ExtractorRegistry(
                new uk.ac.kcl.medtraj.extraction.ExtractionProperties(), null, null, new RuleBasedMedicationExtractor()), kafka, mapper,
                new uk.ac.kcl.medtraj.common.copies.CopyDetector(store, new uk.ac.kcl.medtraj.common.copies.CopyDetectionProperties()));
        service.sleeper = sleeps::add;
        // the deployment's vocabulary, at version 7 (the built-in terms)
        when(vocabularies.get(anyInt())).thenReturn(uk.ac.kcl.medtraj.core.nlp.Vocabulary.of("7",
                uk.ac.kcl.medtraj.core.nlp.Vocabulary.builtInSideEffects(), uk.ac.kcl.medtraj.core.nlp.Vocabulary.builtInResponses()));
        when(store.getNote("doc")).thenReturn(new NoteDocument("1", "doc", "doc", "p1", LocalDate.of(2021, 1, 1), "Note",
                "Started olanzapine 10mg nocte.", "job", NoteDocument.PENDING, null, null, null, null, null));
    }

    @Test
    void retriesWhileTheApiIsNotYetResolvableThenSucceeds() {
        ResourceAccessException dnsFailure = new ResourceAccessException("I/O error",
                new java.io.IOException(new UnknownHostException("api-service")));
        when(scopes.get("1", 1)).thenThrow(dnsFailure).thenThrow(dnsFailure).thenReturn(SCOPE);

        service.process(EVENT);

        assertThat(sleeps).containsExactly(2_000L, 4_000L);
        verify(store).replaceMentions(any(), argThat(m -> m.size() == 1), any());
        verify(store).markNote(eq("doc"), eq(NoteDocument.DONE), anyString(), eq(1), isNull(), eq(7));   // read with vocabulary v7
        verify(store, never()).markNote(anyString(), eq(NoteDocument.FAILED), anyString(), any(), anyString());
        verify(kafka).send(eq(Topics.PIPELINE_EVENTS), eq("job"), contains("\"EXTRACTED\""));
    }

    @Test
    void givesUpAfterTheBackOffScheduleAndMarksTheNoteFailed() {
        when(scopes.get("1", 1)).thenThrow(new ResourceAccessException("down"));

        service.process(EVENT);

        assertThat(sleeps).hasSize(ExtractionService.BACKOFF_MS.length);
        verify(store).markNote(eq("doc"), eq(NoteDocument.FAILED), anyString(), isNull(), anyString());
        verify(kafka).send(eq(Topics.PIPELINE_EVENTS), eq("job"), contains("\"FAILED\""));
    }

    @Test
    void problemsWithTheNoteItselfFailImmediately() {
        when(scopes.get("1", 1)).thenReturn(SCOPE);
        doThrow(new IllegalStateException("3 mentions failed to index")).when(store).replaceMentions(any(), any(), any());

        service.process(EVENT);

        assertThat(sleeps).isEmpty();
        verify(store).markNote(eq("doc"), eq(NoteDocument.FAILED), anyString(), isNull(), anyString());
    }

    @Test
    void classifiesTransientErrors() {
        assertThat(ExtractionService.isTransient(new ResourceAccessException("x"))).isTrue();
        assertThat(ExtractionService.isTransient(new RuntimeException(new java.net.ConnectException()))).isTrue();
        assertThat(ExtractionService.isTransient(new IllegalArgumentException("bad note"))).isFalse();
        verifyNoInteractions(kafka);
    }

    @Test
    void skipsPausedCancelledAndAlreadyExtractedNotesAndMessagesFromEarlierJobs() {
        for (String[] c : new String[][]{{NoteDocument.PAUSED, "job"}, {NoteDocument.CANCELLED, "job"},
                {NoteDocument.DONE, "job"}, {NoteDocument.PENDING, "a-later-job"}}) {
            when(store.getNote("doc")).thenReturn(new NoteDocument("1", "doc", "doc", "p1", LocalDate.of(2021, 1, 1), "Note",
                    "Started olanzapine 10mg nocte.", c[1], c[0], null, null, null, null, null));
            service.process(EVENT);
        }
        verify(store, never()).replaceMentions(any(), any(), any());
        verify(store, never()).markNote(anyString(), anyString(), any(), any(), any());
        verify(store, never()).markNote(anyString(), anyString(), any(), any(), any(), any());
        verify(kafka, never()).send(anyString(), anyString(), anyString());
    }
}
