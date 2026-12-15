package uk.ac.kcl.medtraj.api.ingest;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import uk.ac.kcl.medtraj.api.config.ApiProperties;
import uk.ac.kcl.medtraj.api.datasource.DataSourceService;
import uk.ac.kcl.medtraj.api.ingest.IngestionJob.Phase;
import uk.ac.kcl.medtraj.api.ingest.PipelinePublisher.Queued;
import uk.ac.kcl.medtraj.api.ontology.OntologyService;
import uk.ac.kcl.medtraj.api.project.ProjectService;
import uk.ac.kcl.medtraj.common.search.DocumentStore;
import uk.ac.kcl.medtraj.common.search.Indices;
import uk.ac.kcl.medtraj.common.search.MedicationDocument;
import uk.ac.kcl.medtraj.common.search.NoteDocument;
import uk.ac.kcl.medtraj.common.search.OpenSearchClient;
import uk.ac.kcl.medtraj.common.search.Queries;
import uk.ac.kcl.medtraj.core.model.OntologyConcept;
import uk.ac.kcl.medtraj.core.nlp.ConceptMatcher;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Background processing of uploaded files. Notes are validated, indexed in OpenSearch as
 * PENDING and handed to the extraction service through Kafka; structured medication records
 * are normalised to the ontology and indexed directly.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class IngestWorker {

    private final JobService jobs;
    private final DocumentStore store;
    private final PipelinePublisher publisher;
    private final OntologyService ontology;
    private final OpenSearchClient client;
    private final Indices indices;
    private final ApiProperties props;
    private final DataSourceService dataSources;
    private final ProjectService projects;

    private static final class Validation {
        int rejected;
        final List<String> errors = new ArrayList<>();
        final int maxErrors;

        Validation(int maxErrors) {
            this.maxErrors = maxErrors;
        }

        void reject(long line, String message) {
            rejected++;
            if (errors.size() < maxErrors) errors.add("row " + line + ": " + message);
        }

        String summary(String prefix) {
            StringBuilder sb = new StringBuilder(prefix);
            if (rejected > 0) sb.append(" ").append(rejected).append(" row(s) rejected. ").append(String.join("; ", errors));
            return sb.toString();
        }
    }

    @Async
    public void processNotes(String jobId, Path file, Long projectId, int scopeVersion, ImportMode mode) {
        try (RowSource rows = CsvRowSource.open(file)) {
            ingestNotes(jobId, rows, projectId, scopeVersion, mode);
        } catch (Exception e) {
            log.error("Notes upload {} failed", jobId, e);
            jobs.fail(jobId, "Upload failed: " + e.getMessage());
        } finally {
            deleteQuietly(file);
        }
    }

    /** Imports notes returned by a SQL query against a registered database connection. */
    @Async
    public void importNotes(String jobId, Long dataSourceId, String sql, Long projectId, int scopeVersion,
                            ImportMode mode) {
        try (RowSource rows = dataSources.openQuery(dataSourceId, sql)) {
            ingestNotes(jobId, rows, projectId, scopeVersion, mode);
        } catch (Exception e) {
            log.error("Notes database import {} failed", jobId, e);
            jobs.fail(jobId, "Database import failed: " + e.getMessage());
        }
    }

    private void ingestNotes(String jobId, RowSource rows, Long projectId, int scopeVersion, ImportMode mode)
            throws Exception {
        String projectKey = String.valueOf(projectId);
        Validation v = new Validation(props.getIngest().getMaxReportedErrors());
        int submitted = 0;
        jobs.startPhase(jobId, Phase.PARSING);
        List<String> headers = rows.headers();
        String idCol = require(CsvSupport.column(headers, CsvSupport.NOTE_ID), "note_id");
        String patientCol = require(CsvSupport.column(headers, CsvSupport.PATIENT), "patient_id");
        String dateCol = require(CsvSupport.column(headers, CsvSupport.DATE), "date");
        String textCol = require(CsvSupport.column(headers, CsvSupport.TEXT), "text");
        String typeCol = CsvSupport.column(headers, CsvSupport.NOTE_TYPE).orElse(null);

        List<NoteDocument> batch = new ArrayList<>();
        Instant now = DocumentStore.now();
        while (rows.next()) {
            try {
                String sourceId = CsvSupport.sourceId(rows.get(idCol), "note_id");
                String patient = rows.get(patientCol);
                String text = rows.get(textCol);
                if (patient.isEmpty()) throw new IllegalArgumentException("missing patient id");
                if (text.isEmpty()) throw new IllegalArgumentException("empty note text");
                LocalDate date = CsvSupport.parseDate(rows.get(dateCol));
                String type = typeCol == null || rows.get(typeCol).isEmpty() ? "Clinical note" : rows.get(typeCol);
                batch.add(new NoteDocument(projectKey, NoteDocument.key(projectKey, sourceId), sourceId, patient, date, type,
                        text,
                        jobId, NoteDocument.PENDING, null, null, null, now, null));
            } catch (IllegalArgumentException e) {
                v.reject(rows.rowNumber(), e.getMessage());
            }
            if (batch.size() >= props.getIngest().getBatchSize()) {
                if (stopRequested(jobId)) {
                    cancelledNotes(jobId, projectId, submitted, mode);
                    return;
                }
                submitted += submitNotes(jobId, projectKey, scopeVersion, batch);
                holdIfPaused(jobId, projectId, IngestionJob.Type.NOTES);
                batch.clear();
            }
        }
        if (stopRequested(jobId)) {
            cancelledNotes(jobId, projectId, submitted, mode);
            return;
        }
        submitted += submitNotes(jobId, projectKey, scopeVersion, batch);
        holdIfPaused(jobId, projectId, IngestionJob.Type.NOTES);
        String replaced = "";
        if (mode == ImportMode.REPLACE) {
            replaced = submitted == 0 ? " No valid rows, so the existing notes were kept."
                    : " " + store.deleteNotesNotFromJob(projectKey, jobId) + " previous note(s) not in this import removed.";
            if (submitted > 0) projects.touchData(projectId);
        }
        jobs.finishSubmission(jobId, submitted, v.rejected, 0,
                v.summary(submitted + " note(s) from " + rows.describe() + " queued for extraction." + replaced),
                Phase.EXTRACTING);
        jobs.completeIfDone(jobId);
    }

    /** Indexes a batch of notes and publishes extraction events; returns how many were submitted. */
    private int submitNotes(String jobId, String projectKey, int scopeVersion, List<NoteDocument> batch) {
        if (batch.isEmpty()) return 0;
        Set<String> failedIds = new HashSet<>(store.indexNotes(batch));
        List<Queued> queued = batch.stream().filter(n -> !failedIds.contains(n.docId()))
                .map(n -> new Queued(n.docId(), n.patientId())).toList();
        int publishFailures = queue(jobId, projectKey, scopeVersion, queued);
        int indexFailures = failedIds.size();
        // Failures count towards the job total so that it can still complete.
        jobs.addFailed(jobId, indexFailures + publishFailures);
        jobs.addSubmitted(jobId, batch.size());
        return batch.size();
    }

    @Async
    public void processMedications(String jobId, Path file, Long projectId, ImportMode mode) {
        try (RowSource rows = CsvRowSource.open(file)) {
            ingestMedications(jobId, rows, projectId, mode);
        } catch (Exception e) {
            log.error("Medication upload {} failed", jobId, e);
            jobs.fail(jobId, "Upload failed: " + e.getMessage());
        } finally {
            deleteQuietly(file);
        }
    }

    /** Imports prescribing records returned by a SQL query against a registered database connection. */
    @Async
    public void importMedications(String jobId, Long dataSourceId, String sql, Long projectId, ImportMode mode) {
        try (RowSource rows = dataSources.openQuery(dataSourceId, sql)) {
            ingestMedications(jobId, rows, projectId, mode);
        } catch (Exception e) {
            log.error("Medication database import {} failed", jobId, e);
            jobs.fail(jobId, "Database import failed: " + e.getMessage());
        }
    }

    private void ingestMedications(String jobId, RowSource rows, Long projectId, ImportMode mode) throws Exception {
        String projectKey = String.valueOf(projectId);
        Validation v = new Validation(props.getIngest().getMaxReportedErrors());
        int accepted = 0;
        int unmapped = 0;
        jobs.startPhase(jobId, Phase.PARSING);
        ConceptMatcher matcher = ontology.fullMatcher();
        List<String> headers = rows.headers();
        String idCol = require(CsvSupport.column(headers, CsvSupport.RECORD_ID), "record_id");
        String patientCol = require(CsvSupport.column(headers, CsvSupport.PATIENT), "patient_id");
        String drugCol = require(CsvSupport.column(headers, CsvSupport.DRUG), "medication");
        String dateCol = require(CsvSupport.column(headers, CsvSupport.DATE), "date");
        String doseCol = CsvSupport.column(headers, CsvSupport.DOSE).orElse(null);

        List<MedicationDocument> batch = new ArrayList<>();
        Instant now = DocumentStore.now();
        while (rows.next()) {
            try {
                String sourceId = CsvSupport.sourceId(rows.get(idCol), "record_id");
                String patient = rows.get(patientCol);
                String drug = rows.get(drugCol);
                if (patient.isEmpty()) throw new IllegalArgumentException("missing patient id");
                if (drug.isEmpty()) throw new IllegalArgumentException("missing medication");
                LocalDate date = CsvSupport.parseDate(rows.get(dateCol));
                Optional<OntologyConcept> concept = matcher.normaliseDrug(drug);
                if (concept.isEmpty()) unmapped++;
                String dose = doseCol == null || rows.get(doseCol).isEmpty() ? null : rows.get(doseCol);
                batch.add(new MedicationDocument(projectKey, NoteDocument.key(projectKey, sourceId), sourceId, patient, drug,
                        concept.map(OntologyConcept::id).orElse(null), concept.map(OntologyConcept::name).orElse(null),
                        concept.map(OntologyConcept::drugClass).orElse(null), date, dose, jobId, now));
            } catch (IllegalArgumentException e) {
                v.reject(rows.rowNumber(), e.getMessage());
            }
            if (batch.size() >= props.getIngest().getBatchSize()) {
                if (stopRequested(jobId)) {
                    jobs.note(jobId, accepted + " record(s) were imported before the cancel; the rest was not read"
                            + (mode == ImportMode.REPLACE ? " and the existing records were kept." : "."));
                    return;
                }
                accepted += indexMedications(jobId, batch);
                batch.clear();
            }
        }
        if (stopRequested(jobId)) {
            jobs.note(jobId, accepted + " record(s) were imported before the cancel; the rest was not read"
                    + (mode == ImportMode.REPLACE ? " and the existing records were kept." : "."));
            return;
        }
        accepted += indexMedications(jobId, batch);
        String msg = accepted + " record(s) from " + rows.describe() + " indexed"
                + (unmapped > 0 ? ", " + unmapped + " not mapped to the ontology" : "") + ".";
        if (mode == ImportMode.REPLACE) {
            msg += accepted == 0 ? " No valid rows, so the existing records were kept."
                    : " " + store.deleteMedicationsNotFromJob(projectKey, jobId) + " previous record(s) not in this import removed.";
        }
        jobs.finishSubmission(jobId, accepted, v.rejected, unmapped, v.summary(msg), Phase.INDEXING);
        jobs.completeIfDone(jobId);
    }

    private int indexMedications(String jobId, List<MedicationDocument> batch) {
        if (batch.isEmpty()) return 0;
        int failed = store.indexMedications(batch).size();
        jobs.addProcessed(jobId, batch.size() - failed);
        jobs.addFailed(jobId, failed);
        jobs.addSubmitted(jobId, batch.size());
        return batch.size();
    }

    // ------------------------------------------------------------------ pause, resume, cancel

    private static final class JobCancelled extends RuntimeException {
        JobCancelled() {
            super(null, null, false, false);
        }
    }

    /** Waits while the job is paused (reading stops after the current batch); true if it has been cancelled. */
    private boolean stopRequested(String jobId) throws InterruptedException {
        while (true) {
            IngestionJob.Status s = jobs.status(jobId);
            if (s == IngestionJob.Status.CANCELLED) return true;
            if (s != IngestionJob.Status.PAUSED) return false;
            Thread.sleep(2000);
        }
    }

    /** Notes queued just as the job was paused or cancelled get the same treatment as the rest. */
    private void holdIfPaused(String jobId, Long projectId, IngestionJob.Type type) {
        IngestionJob.Status s = jobs.status(jobId);
        if (s == IngestionJob.Status.PAUSED) jobs.holdNotes(type, projectId, jobId);
        else if (s == IngestionJob.Status.CANCELLED) jobs.cancelNotes(type, projectId, jobId);
    }

    private void cancelledNotes(String jobId, Long projectId, int submitted, ImportMode mode) {
        long n = jobs.cancelNotes(IngestionJob.Type.NOTES, projectId, jobId);
        jobs.note(jobId, submitted + " note(s) were queued before the cancel, " + n + " of them not extracted; the rest of the"
                + " source was not read" + (mode == ImportMode.REPLACE ? " and the existing notes were kept." : "."));
    }

    /**
     * Publishes the notes' extraction messages. A note that could not be queued is marked failed straight away:
     * left waiting, it would never be extracted and its job would never complete. Returns how many failed.
     */
    private int queue(String jobId, String projectKey, int scopeVersion, List<Queued> batch) {
        if (batch.isEmpty()) return 0;
        List<String> failed = publisher.publishFailures(jobId, projectKey, scopeVersion, batch);
        for (String docId : failed) {
            try {
                store.markNote(docId, NoteDocument.FAILED, null, null, "Could not be queued for extraction");
            } catch (Exception e) {
                log.warn("Could not mark {} as failed: {}", docId, e.getMessage());
            }
        }
        return failed.size();
    }

    /** After a resume: puts the job's paused notes back in the queue. */
    @Async
    public void requeuePaused(String jobId, Long projectId, int scopeVersion) {
        String projectKey = String.valueOf(projectId);
        try {
            store.setJobNoteStatus(projectKey, jobId, NoteDocument.PAUSED, NoteDocument.PENDING);
            List<Queued> batch = new ArrayList<>();
            int[] failed = {0};
            store.scanJobNotes(projectKey, jobId, NoteDocument.PENDING, (docId, patientId) -> {
                batch.add(new Queued(docId, patientId));
                if (batch.size() >= 1000) {
                    failed[0] += queue(jobId, projectKey, scopeVersion, batch);
                    batch.clear();
                }
            });
            failed[0] += queue(jobId, projectKey, scopeVersion, batch);
            jobs.addFailed(jobId, failed[0]);
            jobs.completeIfDone(jobId);
        } catch (Exception e) {
            log.error("Resuming job {} failed", jobId, e);
            jobs.note(jobId, "Resuming failed: " + e.getMessage());
        }
    }

    /** Re-queues every note in the project, e.g. after the medication scope changed. */
    @Async
    public void reprocess(String jobId, Long projectId, int scopeVersion) {
        reprocess(jobId, projectId, scopeVersion, false);
    }

    /**
     * Re-queues the project's notes: all of them, or with {@code retryOnly} only those read by a fallback (rules)
     * because medSpaCy or the LLM failed, and those whose extraction failed. Each note's previous mentions are
     * replaced when it is extracted successfully.
     */
    @Async
    public void reprocess(String jobId, Long projectId, int scopeVersion, boolean retryOnly) {
        String projectKey = String.valueOf(projectId);
        com.fasterxml.jackson.databind.node.ObjectNode selection = retryOnly
                ? DocumentStore.notesToRetry(projectKey) : Queries.project(projectKey).build();
        try {
            jobs.startPhase(jobId, Phase.QUEUEING);
            // notes uploaded before copied-text detection have no fingerprints: add them first, so any note can be
            // found as the source of a copy
            long fp = store.backfillFingerprints(projectKey);
            if (fp > 0) jobs.note(jobId, fp + " note(s) fingerprinted for copied-text detection.");
            store.markPending(selection, jobId);
            List<Queued> batch = new ArrayList<>();
            int[] total = {0};
            client.scan(indices.notes(), selection, List.of("docId"),
                    List.of("docId", "patientId"), 1000, hit -> {
                        JsonHit h = new JsonHit(hit.path("_source").path("docId").asText(),
                                hit.path("_source").path("patientId").asText());
                        batch.add(new Queued(h.docId, h.patientId));
                        total[0]++;
                        if (batch.size() >= 1000) {
                            // a paused re-run keeps queueing (its notes are held as paused); a cancel stops it
                            if (jobs.status(jobId) == IngestionJob.Status.CANCELLED) throw new JobCancelled();
                            jobs.addFailed(jobId, queue(jobId, projectKey, scopeVersion, batch));
                            jobs.addSubmitted(jobId, batch.size());
                            holdIfPaused(jobId, projectId, IngestionJob.Type.REPROCESS);
                            batch.clear();
                        }
                    });
            jobs.addFailed(jobId, queue(jobId, projectKey, scopeVersion, batch));
            jobs.addSubmitted(jobId, batch.size());
            holdIfPaused(jobId, projectId, IngestionJob.Type.REPROCESS);
            jobs.finishSubmission(jobId, total[0], 0, 0, total[0] + (retryOnly
                    ? " note(s) that fell back to the rules or failed re-queued for extraction."
                    : " note(s) re-queued for extraction."), Phase.EXTRACTING);
            jobs.completeIfDone(jobId);
        } catch (JobCancelled c) {
            long n = jobs.cancelNotes(IngestionJob.Type.REPROCESS, projectId, jobId);
            jobs.note(jobId, n + " note(s) not re-extracted.");
        } catch (Exception e) {
            log.error("Reprocessing {} failed", jobId, e);
            jobs.fail(jobId, "Reprocessing failed: " + e.getMessage());
        }
    }

    private record JsonHit(String docId, String patientId) {
    }

    private static String require(Optional<String> column, String name) {
        return column.orElseThrow(() -> new IllegalStateException("Missing required column '" + name + "'"));
    }


    private static void deleteQuietly(Path file) {
        try {
            Files.deleteIfExists(file);
        } catch (Exception ignored) {
            // temp file clean-up is best effort
        }
    }
}
