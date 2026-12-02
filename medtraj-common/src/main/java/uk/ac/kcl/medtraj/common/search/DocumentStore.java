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

/** Write-side operations on the clinical data indices shared by both services. */
@Component
@RequiredArgsConstructor
public class DocumentStore {

    private final OpenSearchClient client;
    private final Indices indices;

    public static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MILLIS);
    }

    /** Bulk-indexes notes; returns the ids of notes that failed to index. */
    public List<String> indexNotes(List<NoteDocument> notes) {
        StringBuilder sb = new StringBuilder();
        for (NoteDocument n : notes) sb.append(client.bulkIndexLine(indices.notes(), n.docId(), n));
        return client.bulk(sb.toString(), true);
    }

    /** Bulk-indexes structured medication records; returns the ids that failed to index. */
    public List<String> indexMedications(List<MedicationDocument> records) {
        StringBuilder sb = new StringBuilder();
        for (MedicationDocument r : records) sb.append(client.bulkIndexLine(indices.medications(), r.recordId(), r));
        return client.bulk(sb.toString(), true);
    }

    public NoteDocument getNote(String docId) {
        JsonNode res = client.getOrNull("/" + indices.notes() + "/_doc/" + docId);
        if (res == null || !res.path("found").asBoolean(false)) return null;
        return client.convert(res.get("_source"), NoteDocument.class);
    }

    /** Replaces all mentions for a note (idempotent re-extraction). */
    public void replaceMentions(NoteDocument note, List<MedicationMention> mentions) {
        client.deleteByQuery(indices.mentions(), Queries.project(note.projectId()).term("docId", note.docId()).build());
        Instant ts = now();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < mentions.size(); i++) {
            MentionDocument d = MentionDocument.of(note, i, mentions.get(i), ts);
            sb.append(client.bulkIndexLine(indices.mentions(), d.mentionId(), d));
        }
        List<String> failed = client.bulk(sb.toString(), false);
        if (!failed.isEmpty()) {
            throw new IllegalStateException(failed.size() + " mentions failed to index for " + note.docId());
        }
    }

    public void markNote(String docId, String status, String extractor, Integer mentionCount, String error) {
        ObjectNode body = client.object();
        ObjectNode doc = body.putObject("doc");
        doc.put("extractionStatus", status);
        if (extractor != null) doc.put("extractor", extractor);
        if (mentionCount != null) doc.put("mentionCount", mentionCount);
        if (error != null) doc.put("error", error.length() > 2000 ? error.substring(0, 2000) : error);
        else doc.putNull("error");
        doc.put("extractedAt", now().toString());
        client.post("/" + indices.notes() + "/_update/" + docId + "?retry_on_conflict=3", body);
    }

    /** Marks every note in a project as pending re-extraction. */
    public void markAllPending(String projectId) {
        ObjectNode body = client.object();
        body.set("query", Queries.project(projectId).build());
        body.putObject("script").put("lang", "painless").put("source", "ctx._source.extractionStatus = 'PENDING'");
        client.post("/" + indices.notes() + "/_update_by_query?conflicts=proceed&refresh=true", body);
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
