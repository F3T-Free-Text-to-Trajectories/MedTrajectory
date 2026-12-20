package uk.ac.kcl.medtraj.common.search;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import uk.ac.kcl.medtraj.core.model.MedicationMention;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Write-side operations on the clinical data indices shared by both services. */
@Component
@RequiredArgsConstructor
public class DocumentStore {

    private final OpenSearchClient client;
    private final Indices indices;

    public static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MILLIS);
    }

    /** Fingerprints stored with each note, for finding text copied between a patient's notes. */
    private int maxFingerprints = 600;

    public void setMaxFingerprints(int max) {
        this.maxFingerprints = max;
    }

    /** Bulk-indexes notes, each with its text fingerprints; returns the ids of notes that failed to index. */
    public List<String> indexNotes(List<NoteDocument> notes) {
        StringBuilder sb = new StringBuilder();
        for (NoteDocument n : notes) sb.append(client.bulkIndexLine(indices.notes(), n.docId(), withFingerprints(n)));
        return client.bulk(sb.toString(), true);
    }

    private com.fasterxml.jackson.databind.node.ObjectNode withFingerprints(NoteDocument n) {
        com.fasterxml.jackson.databind.node.ObjectNode node = client.mapper().valueToTree(n);
        com.fasterxml.jackson.databind.node.ArrayNode fp = node.putArray(FINGERPRINTS);
        uk.ac.kcl.medtraj.common.copies.TextFingerprints.fingerprints(n.text(), maxFingerprints).forEach(fp::add);
        return node;
    }

    /** The field holding a note's text fingerprints (not part of {@link NoteDocument}). */
    public static final String FINGERPRINTS = "fp";

    /** A note compared for copied text: id, date and text. */
    public record NoteText(String docId, java.time.LocalDate date, String text, String extractionStatus) {
    }

    /**
     * The patient's other notes sharing the most fingerprints with {@code text}, dated on or before {@code date}
     * ({@code earlier}) or after it; at most {@code size}, the most similar first.
     */
    public List<NoteText> notesSharingText(String projectId, String patientId, String excludeDocId,
                                           java.time.LocalDate date, String text, boolean earlier, int size) {
        List<String> fps = uk.ac.kcl.medtraj.common.copies.TextFingerprints.fingerprints(text, 400);
        if (fps.isEmpty() || patientId == null || date == null) return List.of();
        com.fasterxml.jackson.databind.node.ObjectNode body = client.object();
        body.put("size", size);
        com.fasterxml.jackson.databind.node.ObjectNode bool = body.putObject("query").putObject("bool");
        com.fasterxml.jackson.databind.node.ArrayNode filter = bool.putArray("filter");
        filter.addObject().putObject("term").put("projectId", projectId);
        filter.addObject().putObject("term").put("patientId", patientId);
        filter.addObject().putObject("range").putObject("date").put(earlier ? "lte" : "gt", date.toString());
        bool.putArray("must_not").addObject().putObject("term").put("docId", excludeDocId);
        com.fasterxml.jackson.databind.node.ArrayNode should = bool.putArray("should");
        for (String f : fps) should.addObject().putObject("term").put(FINGERPRINTS, f);
        bool.put("minimum_should_match", 2);
        com.fasterxml.jackson.databind.node.ArrayNode src = body.putArray("_source");
        src.add("docId").add("date").add("text").add("extractionStatus");
        List<NoteText> out = new ArrayList<>();
        for (JsonNode hit : client.post("/" + indices.notes() + "/_search", body).path("hits").path("hits")) {
            JsonNode s = hit.path("_source");
            String d = s.path("date").asText(null);
            out.add(new NoteText(s.path("docId").asText(), d == null ? null : java.time.LocalDate.parse(d.substring(0, 10)),
                    s.path("text").asText(""), s.path("extractionStatus").asText(null)));
        }
        return out;
    }

    /** A stored mention's position and current origin, for re-checking it. */
    public record MentionRef(String mentionId, int start, int end, String copiedFrom, java.time.LocalDate sourceDate) {
    }

    public List<MentionRef> mentionRefs(String projectId, String docId) {
        List<MentionRef> out = new ArrayList<>();
        client.scan(indices.mentions(), Queries.project(projectId).term("docId", docId).build(), List.of("mentionId"),
                List.of("mentionId", "start", "end", "copiedFrom", "sourceDate"), 1000, hit -> {
                    JsonNode s = hit.path("_source");
                    String sd = s.path("sourceDate").asText(null);
                    out.add(new MentionRef(s.path("mentionId").asText(), s.path("start").asInt(), s.path("end").asInt(),
                            s.path("copiedFrom").asText(null), sd == null ? null : java.time.LocalDate.parse(sd)));
                });
        return out;
    }

    /** Sets the origin of stored mentions (null clears it). */
    public void updateMentionOrigins(java.util.Map<String, uk.ac.kcl.medtraj.common.copies.CopyOrigin> origins) {
        if (origins.isEmpty()) return;
        StringBuilder sb = new StringBuilder();
        for (var e : origins.entrySet()) {
            com.fasterxml.jackson.databind.node.ObjectNode action = client.object();
            action.putObject("update").put("_index", indices.mentions()).put("_id", e.getKey());
            com.fasterxml.jackson.databind.node.ObjectNode doc = client.object();
            com.fasterxml.jackson.databind.node.ObjectNode d = doc.putObject("doc");
            if (e.getValue() == null) {
                d.putNull("copiedFrom");
                d.putNull("sourceDate");
            } else {
                d.put("copiedFrom", e.getValue().docId());
                d.put("sourceDate", e.getValue().date() == null ? null : e.getValue().date().toString());
            }
            sb.append(client.toJson(action)).append('\n').append(client.toJson(doc)).append('\n');
        }
        client.bulk(sb.toString(), false);
    }

    /**
     * Adds fingerprints to a project's notes indexed before copied-text detection existed. Returns how many were
     * updated. Run before re-extraction, so every note can be found as the source of a copy.
     */
    public long backfillFingerprints(String projectId) {
        long[] n = {0};
        StringBuilder[] sb = {new StringBuilder()};
        ObjectNode query = Queries.project(projectId).build();
        ObjectNode missing = client.object();
        com.fasterxml.jackson.databind.node.ObjectNode b = missing.putObject("bool");
        b.putArray("filter").add(query);
        b.putArray("must_not").addObject().putObject("exists").put("field", FINGERPRINTS);
        client.scan(indices.notes(), missing, List.of("docId"), List.of("docId", "text"), 500, hit -> {
            JsonNode s = hit.path("_source");
            com.fasterxml.jackson.databind.node.ObjectNode action = client.object();
            action.putObject("update").put("_index", indices.notes()).put("_id", s.path("docId").asText());
            com.fasterxml.jackson.databind.node.ObjectNode doc = client.object();
            com.fasterxml.jackson.databind.node.ArrayNode fp = doc.putObject("doc").putArray(FINGERPRINTS);
            uk.ac.kcl.medtraj.common.copies.TextFingerprints.fingerprints(s.path("text").asText(""), maxFingerprints)
                    .forEach(fp::add);
            sb[0].append(client.toJson(action)).append('\n').append(client.toJson(doc)).append('\n');
            if (++n[0] % 500 == 0) {
                client.bulk(sb[0].toString(), false);
                sb[0] = new StringBuilder();
            }
        });
        client.bulk(sb[0].toString(), true);
        return n[0];
    }

    /** Bulk-indexes structured medication records; returns the ids that failed to index. */
    public List<String> indexMedications(List<MedicationDocument> records) {
        StringBuilder sb = new StringBuilder();
        for (MedicationDocument r : records) sb.append(client.bulkIndexLine(indices.medications(), r.recordId(), r));
        return client.bulk(sb.toString(), true);
    }

    public NoteDocument getNote(String docId) {
        JsonNode res = client.getOrNull("/" + indices.notes() + "/_doc/" + docId + "?_source_excludes=" + FINGERPRINTS);
        if (res == null || !res.path("found").asBoolean(false)) return null;
        return client.convert(res.get("_source"), NoteDocument.class);
    }

    /** Replaces all mentions for a note (idempotent re-extraction). */
    public void replaceMentions(NoteDocument note, List<MedicationMention> mentions) {
        replaceMentions(note, mentions, m -> null);
    }

    /** As above, recording where each mention's text comes from (null: the note itself). */
    public void replaceMentions(NoteDocument note, List<MedicationMention> mentions,
                                java.util.function.Function<MedicationMention, uk.ac.kcl.medtraj.common.copies.CopyOrigin> origin) {
        client.deleteByQuery(indices.mentions(), Queries.project(note.projectId()).term("docId", note.docId()).build());
        Instant ts = now();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < mentions.size(); i++) {
            MentionDocument d = MentionDocument.of(note, i, mentions.get(i), ts, origin.apply(mentions.get(i)));
            sb.append(client.bulkIndexLine(indices.mentions(), d.mentionId(), d));
        }
        List<String> failed = client.bulk(sb.toString(), false);
        if (!failed.isEmpty()) {
            throw new IllegalStateException(failed.size() + " mentions failed to index for " + note.docId());
        }
    }

    public void markNote(String docId, String status, String extractor, Integer mentionCount, String error) {
        markNote(docId, status, extractor, mentionCount, error, null);
    }

    /** As above, also recording the version of the side-effect and response vocabulary the note was read with. */
    public void markNote(String docId, String status, String extractor, Integer mentionCount, String error,
                         Integer vocabularyVersion) {
        ObjectNode body = client.object();
        ObjectNode doc = body.putObject("doc");
        doc.put("extractionStatus", status);
        if (vocabularyVersion != null) doc.put("vocabularyVersion", vocabularyVersion);
        if (extractor != null) doc.put("extractor", extractor);
        if (mentionCount != null) doc.put("mentionCount", mentionCount);
        if (error != null) doc.put("error", error.length() > 2000 ? error.substring(0, 2000) : error);
        else doc.putNull("error");
        doc.put("extractedAt", now().toString());
        client.post("/" + indices.notes() + "/_update/" + docId + "?retry_on_conflict=3", body);
    }

    /**
     * Marks every note in a project as pending re-extraction by the given job. The notes take that job's id, so
     * messages still queued from earlier jobs are recognised as stale and skipped.
     */
    public void markAllPending(String projectId, String jobId) {
        markPending(Queries.project(projectId).build(), jobId);
    }

    /** Matches every extractor label that records a fallback: "… (medspacy-fallback)", "… (llm-fallback)". */
    public static final String FALLBACK_PATTERN = "*-fallback)*";

    /**
     * The notes of a project worth extracting again: those read by a fallback because the configured extractor failed
     * or could not be reached (extractor recorded as, e.g., "rules-v1 (medspacy-fallback)"), and those whose
     * extraction failed outright (which keep their previous mentions until they are extracted successfully).
     */
    public static ObjectNode notesToRetry(String projectId) {
        return Queries.project(projectId).anyOf(
                Queries.wildcardQuery("extractor", FALLBACK_PATTERN),
                Queries.termClause("extractionStatus", NoteDocument.FAILED)).build();
    }

    public long countNotes(ObjectNode query) {
        return client.count(indices.notes(), query);
    }

    public long countMentions(ObjectNode query) {
        return client.count(indices.mentions(), query);
    }

    /** As {@link #markAllPending}, for the notes a query selects. */
    public void markPending(ObjectNode query, String jobId) {
        ObjectNode body = client.object();
        body.set("query", query);
        ObjectNode script = body.putObject("script").put("lang", "painless")
                .put("source", "ctx._source.extractionStatus = 'PENDING'; ctx._source.jobId = params.job");
        script.putObject("params").put("job", jobId);
        client.post("/" + indices.notes() + "/_update_by_query?conflicts=proceed&refresh=true", body);
    }

    /** Changes the status of a job's notes from one status to another; returns how many were changed. */
    public long setJobNoteStatus(String projectId, String jobId, String from, String to) {
        ObjectNode body = client.object();
        body.set("query", Queries.project(projectId).term("jobId", jobId).term("extractionStatus", from).build());
        ObjectNode script = body.putObject("script").put("lang", "painless")
                .put("source", "ctx._source.extractionStatus = params.to");
        script.putObject("params").put("to", to);
        JsonNode res = client.post("/" + indices.notes() + "/_update_by_query?conflicts=proceed&refresh=true", body);
        return res.path("updated").asLong();
    }

    /**
     * How many of a job's notes are in each extraction status. The extraction service marks notes without waiting
     * for a refresh, so the index is refreshed first: otherwise the note behind the last progress event can still
     * look pending and the job would never complete. Only called at the end of a job.
     */
    public Map<String, Long> jobNoteStatusCounts(String projectId, String jobId) {
        client.post("/" + indices.notes() + "/_refresh", client.object());
        ObjectNode body = client.object();
        body.put("size", 0);
        body.set("query", Queries.project(projectId).term("jobId", jobId).build());
        body.putObject("aggs").putObject("status").putObject("terms").put("field", "extractionStatus").put("size", 10);
        JsonNode res = client.post("/" + indices.notes() + "/_search", body);
        Map<String, Long> out = new java.util.TreeMap<>();
        for (JsonNode b : res.path("aggregations").path("status").path("buckets")) {
            out.put(b.path("key").asText(), b.path("doc_count").asLong());
        }
        return out;
    }

    /** Calls the consumer with (docId, patientId) for each of a job's notes in the given status. */
    public void scanJobNotes(String projectId, String jobId, String status, java.util.function.BiConsumer<String, String> each) {
        client.scan(indices.notes(), Queries.project(projectId).term("jobId", jobId).term("extractionStatus", status).build(),
                List.of("docId"), List.of("docId", "patientId"), 1000,
                hit -> each.accept(hit.path("_source").path("docId").asText(), hit.path("_source").path("patientId").asText()));
    }

    /**
     * Deletes a project's notes that were not written by the given job, together with their extracted mentions.
     * Used when an import replaces the project's notes; returns the number of notes removed.
     */
    public long deleteNotesNotFromJob(String projectId, String keepJobId) {
        JsonNode stale = Queries.project(projectId).notTerm("jobId", keepJobId).build();
        List<String> ids = new ArrayList<>();
        long[] removed = {0};
        client.scan(indices.notes(), stale, List.of("docId"), List.of("docId"), 1000, hit -> {
            ids.add(hit.path("_source").path("docId").asText());
            if (ids.size() >= 1000) {
                removed[0] += deleteNotesAndMentions(projectId, ids);
                ids.clear();
            }
        });
        removed[0] += deleteNotesAndMentions(projectId, ids);
        return removed[0];
    }

    private long deleteNotesAndMentions(String projectId, List<String> docIds) {
        if (docIds.isEmpty()) return 0;
        client.deleteByQuery(indices.mentions(), Queries.project(projectId).terms("docId", docIds).build());
        return client.deleteByQuery(indices.notes(), Queries.project(projectId).terms("docId", docIds).build());
    }

    /** Deletes a project's medication records that were not written by the given job; returns how many. */
    public long deleteMedicationsNotFromJob(String projectId, String keepJobId) {
        return client.deleteByQuery(indices.medications(), Queries.project(projectId).notTerm("jobId", keepJobId).build());
    }

    /** Removes every document belonging to a project from all indices. */
    public void deleteProject(String projectId) {
        for (String index : indices.all()) client.deleteByQuery(index, Queries.project(projectId).build());
    }
}
