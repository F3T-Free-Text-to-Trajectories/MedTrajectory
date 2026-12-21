package uk.ac.kcl.medtraj.extraction.pipeline;

import uk.ac.kcl.medtraj.extraction.ExtractorRegistry;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import uk.ac.kcl.medtraj.common.pipeline.DocumentIngestedEvent;
import uk.ac.kcl.medtraj.common.pipeline.PipelineEvent;
import uk.ac.kcl.medtraj.common.pipeline.Topics;
import uk.ac.kcl.medtraj.common.search.DocumentStore;
import uk.ac.kcl.medtraj.common.search.NoteDocument;
import uk.ac.kcl.medtraj.core.model.MedicationMention;
import uk.ac.kcl.medtraj.core.nlp.AllergySections;
import uk.ac.kcl.medtraj.core.model.ClinicalNote;
import uk.ac.kcl.medtraj.core.nlp.MedicationHistory;
import uk.ac.kcl.medtraj.core.nlp.PostStopEffects;
import uk.ac.kcl.medtraj.core.nlp.PrescribingReasons;
import uk.ac.kcl.medtraj.core.nlp.SideEffectStates;
import uk.ac.kcl.medtraj.core.nlp.RequestedChanges;
import uk.ac.kcl.medtraj.core.nlp.NoteText;
import uk.ac.kcl.medtraj.core.nlp.ConceptMatcher;
import uk.ac.kcl.medtraj.core.nlp.MedicationExtractor;

import java.time.Instant;
import java.util.List;

/**
 * Kafka worker: for each ingested note, loads it from OpenSearch, extracts in-scope medication
 * mentions, stores them, and reports the outcome on the pipeline-events topic.
 * <p>
 * Temporary infrastructure problems (the API or OpenSearch not reachable yet, e.g. while a
 * Swarm service is still starting and its DNS name is not registered) are retried with
 * back-off instead of failing the note. Only problems with the note itself mark it FAILED.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ExtractionService {

    /** Back-off between attempts for transient errors (about 2.5 minutes in total). */
    static final long[] BACKOFF_MS = {2_000, 4_000, 8_000, 15_000, 30_000, 30_000, 30_000, 30_000};

    /** Pauses between retries; replaceable in tests. */
    interface Sleeper {
        void sleep(long millis) throws InterruptedException;
    }

    private final DocumentStore store;
    private final ScopeCache scopes;
    private final VocabularyCache vocabularies;
    private final ExtractorRegistry extractors;
    private final KafkaTemplate<String, String> kafka;
    private final ObjectMapper mapper;
    private final uk.ac.kcl.medtraj.common.copies.CopyDetector copies;

    Sleeper sleeper = Thread::sleep;

    @KafkaListener(topics = Topics.DOCUMENTS_INGESTED, groupId = "extraction-service",
            concurrency = "#{@extractionThreads.noteWorkers()}")
    public void onDocument(String payload) {
        DocumentIngestedEvent event;
        try {
            event = mapper.readValue(payload, DocumentIngestedEvent.class);
        } catch (JsonProcessingException e) {
            log.error("Discarding malformed event: {}", payload);
            return;
        }
        process(event);
    }

    public void process(DocumentIngestedEvent event) {
        for (int attempt = 0; ; attempt++) {
            try {
                extract(event);
                return;
            } catch (Exception e) {
                if (isTransient(e) && attempt < BACKOFF_MS.length) {
                    long wait = BACKOFF_MS[attempt];
                    log.warn("Transient error for {} (attempt {}/{}), retrying in {}s: {}", event.docId(),
                            attempt + 1, BACKOFF_MS.length + 1, wait / 1000, rootMessage(e));
                    try {
                        sleeper.sleep(wait);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        fail(event, e);
                        return;
                    }
                    continue;
                }
                fail(event, e);
                return;
            }
        }
    }

    private void extract(DocumentIngestedEvent event) {
        NoteDocument note = store.getNote(event.docId());
        if (note == null || !event.projectId().equals(note.projectId())) {
            report(event, PipelineEvent.Status.FAILED, 0, "Note not found");
            return;
        }
        // Only a note still waiting for this job is extracted. Anything else is a duplicate delivery (already done),
        // a message from an earlier job (the note was re-imported or re-queued since), or a note whose job was
        // paused or cancelled. Skipping these without an event keeps the job's progress counts right.
        if (!NoteDocument.PENDING.equals(note.extractionStatus())
                || (note.jobId() != null && event.jobId() != null && !note.jobId().equals(event.jobId()))) {
            log.debug("Skipping {}: status {}, job {} (message for job {})", event.docId(), note.extractionStatus(),
                    note.jobId(), event.jobId());
            return;
        }
        ScopeCache.ProjectScope scope = scopes.get(event.projectId(), event.scopeVersion());
        MedicationExtractor extractor = extractors.forChoice(scope.extraction());
        // Extraction reads the note with plain apostrophes ("didn’t" as "didn't", so negation cues match); positions
        // are unchanged, and the text shown from a mention is put back as written
        String text = NoteText.forAnalysis(note.text());
        ClinicalNote analysed = note.toClinicalNote();
        analysed = new ClinicalNote(analysed.docId(), analysed.patientId(), analysed.date(), analysed.noteType(), text);
        uk.ac.kcl.medtraj.core.nlp.Vocabulary vocabulary = vocabularies.get(event.vocabularyVersion());
        List<MedicationMention> mentions = extractor.extract(analysed, scope.matcher(), vocabulary);
        // Then, whichever extractor read the note (README: Medication histories and allergies, Requests and drugs named
        // for comparison, Stops of unknown date):
        mentions = MedicationHistory.labelHistory(mentions, text, note.date());   // dated history lines: historical
        mentions = AllergySections.labelAllergies(mentions, text);                // allergy entries: historical
        mentions = RequestedChanges.apply(mentions, text);                        // asked to stop: current, no stop
        mentions = SideEffectStates.apply(mentions, text, vocabulary);           // "the sedation has settled": no response
        mentions = PrescribingReasons.apply(mentions, text);                      // "started for weight gain": the reason
        mentions = PostStopEffects.apply(mentions, text);                         // what followed a stop: recorded apart
        mentions = NoteText.restore(mentions, text, note.text());
        // Text copied from the patient's older notes (or an older document pasted in) is not current at this date.
        // Detection problems never fail the note: its mentions are then stored as its own.
        uk.ac.kcl.medtraj.common.copies.CopyDetector.Analysis copied = analyseCopies(note);
        store.replaceMentions(note, mentions, m -> copied.originOf(m.start(), m.end()));
        String extractorName = mentions.isEmpty() ? extractor.name() : mentions.get(0).extractor();
        store.markNote(note.docId(), NoteDocument.DONE, extractorName, mentions.size(), null,
                VocabularyCache.versionOf(vocabulary));
        recheckLaterCopies(note);
        report(event, PipelineEvent.Status.EXTRACTED, mentions.size(), null);
    }

    private uk.ac.kcl.medtraj.common.copies.CopyDetector.Analysis analyseCopies(NoteDocument note) {
        try {
            return copies.analyse(note);
        } catch (Exception e) {
            log.warn("Copied-text check failed for {}: {}", note.docId(), rootMessage(e));
            return uk.ac.kcl.medtraj.common.copies.CopyDetector.Analysis.NONE;
        }
    }

    /** Later notes extracted before this one was uploaded may copy it: their mentions are re-attributed. */
    private void recheckLaterCopies(NoteDocument note) {
        try {
            copies.recheckLaterNotes(note);
        } catch (Exception e) {
            log.warn("Re-checking later copies of {} failed: {}", note.docId(), rootMessage(e));
        }
    }

    private void fail(DocumentIngestedEvent event, Exception e) {
        log.warn("Extraction failed for {}: {}", event.docId(), rootMessage(e));
        try {
            store.markNote(event.docId(), NoteDocument.FAILED,
                    extractors.forChoice(scopes.cachedExtraction(event.projectId())).name(), null, e.toString());
        } catch (Exception ignored) {
            // the note may not exist or the store may be down; the pipeline event still records the failure
        }
        report(event, PipelineEvent.Status.FAILED, 0, e.toString());
    }

    /** Connection, DNS and timeout errors, and 5xx responses, are worth retrying. */
    static boolean isTransient(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof ResourceAccessException || t instanceof HttpServerErrorException
                    || t instanceof java.net.UnknownHostException || t instanceof java.net.ConnectException
                    || t instanceof java.net.SocketTimeoutException) {
                return true;
            }
        }
        return false;
    }

    private static String rootMessage(Throwable e) {
        Throwable t = e;
        while (t.getCause() != null && t.getCause() != t) t = t.getCause();
        return t.getClass().getSimpleName() + ": " + t.getMessage();
    }

    private void report(DocumentIngestedEvent event, PipelineEvent.Status status, int mentions, String error) {
        PipelineEvent pe = new PipelineEvent(event.jobId(), event.projectId(), event.docId(), status, mentions,
                extractors.forChoice(scopes.cachedExtraction(event.projectId())).name(), error, Instant.now());
        try {
            kafka.send(Topics.PIPELINE_EVENTS, event.jobId(), mapper.writeValueAsString(pe));
        } catch (JsonProcessingException e) {
            log.error("Could not serialise pipeline event", e);
        }
    }
}
