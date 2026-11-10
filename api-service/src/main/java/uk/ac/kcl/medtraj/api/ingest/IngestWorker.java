package uk.ac.kcl.medtraj.api.ingest;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import uk.ac.kcl.medtraj.api.config.ApiProperties;
import uk.ac.kcl.medtraj.api.ingest.IngestionJob.Phase;
import uk.ac.kcl.medtraj.api.ingest.PipelinePublisher.Queued;
import uk.ac.kcl.medtraj.api.ontology.OntologyService;
import uk.ac.kcl.medtraj.common.search.DocumentStore;
import uk.ac.kcl.medtraj.common.search.Indices;
import uk.ac.kcl.medtraj.common.search.MedicationDocument;
import uk.ac.kcl.medtraj.common.search.NoteDocument;
import uk.ac.kcl.medtraj.common.search.OpenSearchClient;
import uk.ac.kcl.medtraj.common.search.Queries;
import uk.ac.kcl.medtraj.core.model.OntologyConcept;
import uk.ac.kcl.medtraj.core.nlp.ConceptMatcher;

import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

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
    public void processNotes(String jobId, Path file, Long projectId, int scopeVersion) {
        String projectKey = String.valueOf(projectId);
        Validation v = new Validation(props.getIngest().getMaxReportedErrors());
        int submitted = 0;
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8);
             CSVParser parser = CsvSupport.open(reader)) {
            jobs.startPhase(jobId, Phase.PARSING);
            List<String> headers = parser.getHeaderNames();
            String patientCol = require(CsvSupport.column(headers, CsvSupport.PATIENT), "patient_id");
            String dateCol = require(CsvSupport.column(headers, CsvSupport.DATE), "date");
            String textCol = require(CsvSupport.column(headers, CsvSupport.TEXT), "text");
            Optional<String> typeCol = CsvSupport.column(headers, CsvSupport.NOTE_TYPE);

            List<NoteDocument> batch = new ArrayList<>();
            Instant now = DocumentStore.now();
            for (CSVRecord r : parser) {
                long line = r.getRecordNumber() + 1;
                try {
                    String patient = value(r, patientCol);
                    String text = value(r, textCol);
                    if (patient.isEmpty()) throw new IllegalArgumentException("missing patient id");
                    if (text.isEmpty()) throw new IllegalArgumentException("empty note text");
                    LocalDate date = CsvSupport.parseDate(value(r, dateCol));
                    String type = typeCol.map(c -> value(r, c)).filter(s -> !s.isEmpty()).orElse("Clinical note");
                    batch.add(new NoteDocument(projectKey, UUID.randomUUID().toString(), patient, date, type, text,
                            jobId, NoteDocument.PENDING, null, null, null, now, null));
                } catch (IllegalArgumentException e) {
                    v.reject(line, e.getMessage());
                }
                if (batch.size() >= props.getIngest().getBatchSize()) {
                    submitted += submitNotes(jobId, projectKey, scopeVersion, batch);
                    batch.clear();
                }
            }
            submitted += submitNotes(jobId, projectKey, scopeVersion, batch);
            jobs.finishSubmission(jobId, submitted, v.rejected, 0,
                    v.summary(submitted + " note(s) queued for extraction."), Phase.EXTRACTING);
            jobs.completeIfDone(jobId);
        } catch (Exception e) {
            log.error("Notes upload {} failed", jobId, e);
            jobs.fail(jobId, "Upload failed: " + e.getMessage());
        } finally {
            deleteQuietly(file);
        }
    }

    /** Indexes a batch of notes and publishes extraction events; returns how many were submitted. */
    private int submitNotes(String jobId, String projectKey, int scopeVersion, List<NoteDocument> batch) {
        if (batch.isEmpty()) return 0;
        Set<String> failedIds = new HashSet<>(store.indexNotes(batch));
        List<Queued> queued = batch.stream().filter(n -> !failedIds.contains(n.docId()))
                .map(n -> new Queued(n.docId(), n.patientId())).toList();
        int publishFailures = publisher.publish(jobId, projectKey, scopeVersion, queued);
        int indexFailures = failedIds.size();
        // Failures count towards the job total so that it can still complete.
        jobs.addFailed(jobId, indexFailures + publishFailures);
        return batch.size();
    }

    @Async
    public void processMedications(String jobId, Path file, Long projectId) {
        String projectKey = String.valueOf(projectId);
        Validation v = new Validation(props.getIngest().getMaxReportedErrors());
        int accepted = 0;
        int unmapped = 0;
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8);
             CSVParser parser = CsvSupport.open(reader)) {
            jobs.startPhase(jobId, Phase.PARSING);
            ConceptMatcher matcher = ontology.fullMatcher();
            List<String> headers = parser.getHeaderNames();
            String patientCol = require(CsvSupport.column(headers, CsvSupport.PATIENT), "patient_id");
            String drugCol = require(CsvSupport.column(headers, CsvSupport.DRUG), "medication");
            String dateCol = require(CsvSupport.column(headers, CsvSupport.DATE), "date");
            Optional<String> doseCol = CsvSupport.column(headers, CsvSupport.DOSE);

            List<MedicationDocument> batch = new ArrayList<>();
            Instant now = DocumentStore.now();
            for (CSVRecord r : parser) {
                long line = r.getRecordNumber() + 1;
                try {
                    String patient = value(r, patientCol);
                    String drug = value(r, drugCol);
                    if (patient.isEmpty()) throw new IllegalArgumentException("missing patient id");
                    if (drug.isEmpty()) throw new IllegalArgumentException("missing medication");
                    LocalDate date = CsvSupport.parseDate(value(r, dateCol));
                    Optional<OntologyConcept> concept = matcher.normaliseDrug(drug);
                    if (concept.isEmpty()) unmapped++;
                    String dose = doseCol.map(c -> value(r, c)).filter(s -> !s.isEmpty()).orElse(null);
                    batch.add(new MedicationDocument(projectKey, UUID.randomUUID().toString(), patient, drug,
                            concept.map(OntologyConcept::id).orElse(null), concept.map(OntologyConcept::name).orElse(null),
                            concept.map(OntologyConcept::drugClass).orElse(null), date, dose, jobId, now));
                } catch (IllegalArgumentException e) {
                    v.reject(line, e.getMessage());
                }
                if (batch.size() >= props.getIngest().getBatchSize()) {
                    accepted += indexMedications(jobId, batch);
                    batch.clear();
                }
            }
            accepted += indexMedications(jobId, batch);
            String msg = accepted + " record(s) indexed" + (unmapped > 0 ? ", " + unmapped + " not mapped to the ontology" : "") + ".";
            jobs.finishSubmission(jobId, accepted, v.rejected, unmapped, v.summary(msg), Phase.INDEXING);
            jobs.completeIfDone(jobId);
        } catch (Exception e) {
            log.error("Medication upload {} failed", jobId, e);
            jobs.fail(jobId, "Upload failed: " + e.getMessage());
        } finally {
            deleteQuietly(file);
        }
    }

    private int indexMedications(String jobId, List<MedicationDocument> batch) {
        if (batch.isEmpty()) return 0;
        int failed = store.indexMedications(batch).size();
        jobs.addProcessed(jobId, batch.size() - failed);
        jobs.addFailed(jobId, failed);
        return batch.size();
    }

    /** Re-queues every note in the project, e.g. after the medication scope changed. */
    @Async
    public void reprocess(String jobId, Long projectId, int scopeVersion) {
        String projectKey = String.valueOf(projectId);
        try {
            jobs.startPhase(jobId, Phase.INDEXING);
            store.markAllPending(projectKey);
            List<Queued> batch = new ArrayList<>();
            int[] total = {0};
            client.scan(indices.notes(), Queries.project(projectKey).build(), List.of("docId"),
                    List.of("docId", "patientId"), 1000, hit -> {
                        JsonHit h = new JsonHit(hit.path("_source").path("docId").asText(),
                                hit.path("_source").path("patientId").asText());
                        batch.add(new Queued(h.docId, h.patientId));
                        total[0]++;
                        if (batch.size() >= 1000) {
                            jobs.addFailed(jobId, publisher.publish(jobId, projectKey, scopeVersion, batch));
                            batch.clear();
                        }
                    });
            jobs.addFailed(jobId, publisher.publish(jobId, projectKey, scopeVersion, batch));
            jobs.finishSubmission(jobId, total[0], 0, 0, total[0] + " note(s) re-queued for extraction.", Phase.EXTRACTING);
            jobs.completeIfDone(jobId);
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

    private static String value(CSVRecord r, String column) {
        if (!r.isSet(column)) return "";
        String v = r.get(column);
        return v == null ? "" : v.trim();
    }

    private static void deleteQuietly(Path file) {
        try {
            Files.deleteIfExists(file);
        } catch (Exception ignored) {
            // temp file clean-up is best effort
        }
    }
}
