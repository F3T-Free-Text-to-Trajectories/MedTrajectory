package uk.ac.kcl.medtraj.api.analytics;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import uk.ac.kcl.medtraj.common.search.DocumentStore;
import uk.ac.kcl.medtraj.common.search.NoteDocument;
import uk.ac.kcl.medtraj.common.search.Indices;
import uk.ac.kcl.medtraj.common.search.MedicationDocument;
import uk.ac.kcl.medtraj.common.search.MentionDocument;
import uk.ac.kcl.medtraj.common.search.OpenSearchClient;
import uk.ac.kcl.medtraj.common.search.Queries;
import uk.ac.kcl.medtraj.core.analytics.MedicationObservation;
import uk.ac.kcl.medtraj.core.model.OntologyConcept;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;

/** Read-side queries over a project's clinical data in OpenSearch. Every query is filtered by project. */
@Repository
@RequiredArgsConstructor
public class ProjectDataRepository {

    private static final int PAGE = 2000;

    private final OpenSearchClient client;
    private final Indices indices;
    private final uk.ac.kcl.medtraj.common.copies.CopyDetector copies;

    public record ProjectStats(long notes, long patients, long medicationRecords, long unmappedMedicationRecords,
                               long mentions, long pendingNotes, long failedNotes, long pausedNotes, long cancelledNotes) {
    }

    public record PatientSummary(String patientId, long notes, long medicationRecords, LocalDate firstDate,
                                 LocalDate lastDate) {
    }

    /**
     * A note without its text. {@code fallback}: a fallback read it because the configured extractor failed;
     * {@code error}: why its last extraction failed, if it did.
     */
    public record NoteSummary(String docId, String sourceId, String patientId, LocalDate date, String noteType, String extractionStatus,
                              Integer mentionCount, String extractor, String snippet, boolean fallback, String error) {
    }

    /** Documents filter values beyond the extraction statuses: notes read by a fallback, and those plus failed notes. */
    public static final String READ_BY_FALLBACK = "FALLBACK";
    public static final String NEEDS_REEXTRACTION = "RETRY";

    public record PageDto<T>(List<T> items, long total, int page, int size) {
    }

    /**
     * A stretch of a note that is not its own: COPIED from an earlier uploaded note ({@code sourceDocId}), or an
     * EMBEDDED older document (dated {@code sourceDate}) pasted in.
     */
    public record CopiedText(int start, int end, String kind, String sourceDocId, String sourceNoteId,
                             LocalDate sourceDate) {
    }

    public record DocumentDetail(NoteSummary note, String text, List<MentionDocument> mentions, List<CopiedText> copies) {
    }

    // ------------------------------------------------------------------ stats

    public ProjectStats stats(String projectKey) {
        // notes and their extraction statuses in one request
        ObjectNode byStatus = client.object();
        byStatus.put("size", 0);
        byStatus.put("track_total_hits", true);
        byStatus.set("query", Queries.project(projectKey).build());
        byStatus.putObject("aggs").putObject("status").putObject("terms").put("field", "extractionStatus").put("size", 10);
        JsonNode sr = client.post("/" + indices.notes() + "/_search", byStatus);
        long notes = sr.path("hits").path("total").path("value").asLong();
        Map<String, Long> status = new TreeMap<>();
        for (JsonNode b : sr.path("aggregations").path("status").path("buckets")) {
            status.put(b.path("key").asText(), b.path("doc_count").asLong());
        }
        long meds = client.count(indices.medications(), Queries.project(projectKey).build());
        ObjectNode unmappedQuery = Queries.project(projectKey).build();
        ((ObjectNode) unmappedQuery.get("bool")).putArray("must_not").addObject().putObject("exists").put("field", "conceptId");
        long unmapped = client.count(indices.medications(), unmappedQuery);
        long mentions = client.count(indices.mentions(), Queries.project(projectKey).build());

        ObjectNode body = client.object();
        body.put("size", 0);
        body.set("query", Queries.project(projectKey).build());
        body.putObject("aggs").putObject("patients").putObject("cardinality")
                .put("field", "patientId").put("precision_threshold", 40000);
        JsonNode res = client.post("/" + indices.notes() + "," + indices.medications() + "/_search", body);
        long patients = res.path("aggregations").path("patients").path("value").asLong();
        return new ProjectStats(notes, patients, meds, unmapped, mentions, status.getOrDefault("PENDING", 0L),
                status.getOrDefault("FAILED", 0L), status.getOrDefault("PAUSED", 0L), status.getOrDefault("CANCELLED", 0L));
    }

    /** Notes and mentions of the project counted by the extractor that read them. */
    public Map<String, Map<String, Long>> countsByExtractor(String projectKey) {
        Map<String, Map<String, Long>> out = new LinkedHashMap<>();
        for (String index : List.of(indices.notes(), indices.mentions())) {
            ObjectNode body = client.object();
            body.put("size", 0);
            body.set("query", Queries.project(projectKey).build());
            body.putObject("aggs").putObject("by").putObject("terms").put("field", "extractor").put("size", 50);
            Map<String, Long> counts = new LinkedHashMap<>();
            for (JsonNode b : client.post("/" + index + "/_search", body).path("aggregations").path("by").path("buckets")) {
                counts.put(b.path("key").asText(), b.path("doc_count").asLong());
            }
            out.put(index.equals(indices.notes()) ? "notes" : "mentions", counts);
        }
        return out;
    }

    // ------------------------------------------------------------------ patients

    /** Per-patient note/record counts and date range, merged across notes and structured records. */
    public Map<String, PatientSummary> patientSummaries(String projectKey, String patientId) {
        Map<String, long[]> counts = new TreeMap<>();
        Map<String, LocalDate[]> ranges = new TreeMap<>();
        Queries.Bool q1 = Queries.project(projectKey).term("patientId", patientId);
        Queries.Bool q2 = Queries.project(projectKey).term("patientId", patientId);
        collectPatientBuckets(indices.notes(), q1.build(), 0, counts, ranges);
        collectPatientBuckets(indices.medications(), q2.build(), 1, counts, ranges);
        Map<String, PatientSummary> out = new TreeMap<>();
        for (Map.Entry<String, long[]> e : counts.entrySet()) {
            LocalDate[] r = ranges.get(e.getKey());
            out.put(e.getKey(), new PatientSummary(e.getKey(), e.getValue()[0], e.getValue()[1], r[0], r[1]));
        }
        return out;
    }

    private void collectPatientBuckets(String index, JsonNode query, int slot, Map<String, long[]> counts,
                                       Map<String, LocalDate[]> ranges) {
        ObjectNode composite = client.object();
        ObjectNode comp = composite.putObject("composite");
        comp.put("size", 1000);
        comp.putArray("sources").addObject().putObject("p").putObject("terms").put("field", "patientId");
        ObjectNode aggs = composite.putObject("aggregations");
        aggs.putObject("first").putObject("min").put("field", "date").put("format", "yyyy-MM-dd");
        aggs.putObject("last").putObject("max").put("field", "date").put("format", "yyyy-MM-dd");
        client.compositeBuckets(index, query, composite, b -> {
            String pid = b.path("key").path("p").asText();
            counts.computeIfAbsent(pid, k -> new long[2])[slot] = b.path("doc_count").asLong();
            LocalDate first = parseDate(b.path("first").path("value_as_string").asText(null));
            LocalDate last = parseDate(b.path("last").path("value_as_string").asText(null));
            LocalDate[] r = ranges.computeIfAbsent(pid, k -> new LocalDate[2]);
            if (first != null && (r[0] == null || first.isBefore(r[0]))) r[0] = first;
            if (last != null && (r[1] == null || last.isAfter(r[1]))) r[1] = last;
        });
    }

    public Map<String, LocalDate> followUpEnds(String projectKey, String patientId) {
        Map<String, LocalDate> out = new TreeMap<>();
        patientSummaries(projectKey, patientId).forEach((k, v) -> out.put(k, v.lastDate()));
        return out;
    }

    // ------------------------------------------------------------------ documents

    public PageDto<NoteSummary> documents(String projectKey, String patientId, String text, String status,
                                          int page, int size) {
        Queries.Bool q = Queries.project(projectKey).term("patientId", blankToNull(patientId)).match("text", text);
        if (READ_BY_FALLBACK.equalsIgnoreCase(status)) {
            q.wildcard("extractor", DocumentStore.FALLBACK_PATTERN);
        } else if (NEEDS_REEXTRACTION.equalsIgnoreCase(status)) {
            q.anyOf(Queries.wildcardQuery("extractor", DocumentStore.FALLBACK_PATTERN),
                    Queries.termClause("extractionStatus", NoteDocument.FAILED));
        } else {
            q.term("extractionStatus", blankToNull(status));
        }
        ObjectNode body = client.object();
        body.set("query", q.build());
        body.put("from", page * size);
        body.put("size", size);
        body.put("track_total_hits", true);
        ArrayNode sort = body.putArray("sort");
        if (patientId != null && !patientId.isBlank()) sort.addObject().put("date", "asc");
        else sort.addObject().put("date", "desc");
        sort.addObject().put("docId", "asc");
        body.putObject("_source").putArray("excludes").add("text").add(DocumentStore.FINGERPRINTS);
        if (text != null && !text.isBlank()) {
            ObjectNode hl = body.putObject("highlight");
            hl.putObject("fields").putObject("text").put("fragment_size", 160).put("number_of_fragments", 1);
        }
        JsonNode res = client.post("/" + indices.notes() + "/_search", body);
        List<NoteSummary> items = new ArrayList<>();
        for (JsonNode hit : res.path("hits").path("hits")) {
            String snippet = hit.path("highlight").path("text").path(0).asText(null);
            items.add(toSummary(hit.path("_source"), snippet));
        }
        return new PageDto<>(items, res.path("hits").path("total").path("value").asLong(), page, size);
    }

    public List<NoteSummary> patientDocuments(String projectKey, String patientId) {
        List<NoteSummary> out = new ArrayList<>();
        client.scan(indices.notes(), Queries.project(projectKey).term("patientId", patientId).build(),
                List.of("date", "docId"), List.of("docId", "sourceId", "patientId", "date", "noteType", "extractionStatus",
                        "mentionCount", "extractor", "error"), PAGE, hit -> out.add(toSummary(hit.path("_source"), null)));
        return out;
    }

    public DocumentDetail document(String projectKey, String docId) {
        JsonNode res = client.getOrNull("/" + indices.notes() + "/_doc/" + docId + "?_source_excludes=" + DocumentStore.FINGERPRINTS);
        if (res == null || !res.path("found").asBoolean(false)) return null;
        JsonNode src = res.path("_source");
        if (!projectKey.equals(src.path("projectId").asText())) return null; // never cross project boundaries
        List<MentionDocument> mentions = new ArrayList<>();
        client.scan(indices.mentions(), Queries.project(projectKey).term("docId", docId).build(),
                List.of("mentionId"), null, PAGE, hit -> mentions.add(client.convert(hit.path("_source"), MentionDocument.class)));
        mentions.sort((a, b) -> Integer.compare(a.start(), b.start()));
        String text = src.path("text").asText("");
        return new DocumentDetail(toSummary(src, null), text, mentions,
                copiedText(projectKey, src.path("patientId").asText(null), docId, parseDate(src.path("date").asText(null)), text));
    }

    /** The stretches of a note copied from older notes or pasted in as older documents, for the note viewer. */
    private List<CopiedText> copiedText(String projectKey, String patientId, String docId, LocalDate date, String text) {
        List<CopiedText> out = new ArrayList<>();
        try {
            var a = copies.analyse(projectKey, patientId, docId, date, text);
            for (var c : a.olderCopies()) {
                out.add(new CopiedText(c.start(), c.end(), "COPIED", c.sourceDocId(),
                        c.sourceDocId() != null && c.sourceDocId().startsWith(projectKey + ":")
                                ? c.sourceDocId().substring(projectKey.length() + 1) : c.sourceDocId(), c.sourceDate()));
            }
            for (var s : a.embedded()) {
                if (date != null && java.time.temporal.ChronoUnit.DAYS.between(s.date(), date) > a.forwardDays()) {
                    out.add(new CopiedText(s.start(), s.end(), "EMBEDDED", null, null, s.date()));
                }
            }
        } catch (Exception e) {
            // the note is still shown, just without the copied stretches marked
        }
        out.sort(java.util.Comparator.comparingInt(CopiedText::start));
        return out;
    }

    // ------------------------------------------------------------------ observations for analytics

    /** All in-scope observations (note mentions and mapped structured records), optionally for one patient. */
    public List<MedicationObservation> observations(String projectKey, Collection<OntologyConcept> scope,
                                                    String patientId) {
        List<MedicationObservation> out = new ArrayList<>();
        if (scope.isEmpty()) return out;
        Map<String, OntologyConcept> byId = new TreeMap<>();
        scope.forEach(c -> byId.put(c.id(), c));
        List<String> ids = List.copyOf(byId.keySet());

        // a mention copied from an older note is that note's (counted there); one in an older document pasted
        // into the note is placed at that document's date
        forEachMention(projectKey, ids, patientId, m -> {
            if (!m.copied()) out.add(MedicationObservation.fromMention(m.patientId(), m.effectiveDate(), m.docId(), m.toMention()));
        });
        client.scan(indices.medications(), Queries.project(projectKey).terms("conceptId", ids)
                        .term("patientId", patientId).build(), List.of("recordId"), null, PAGE, hit -> {
            MedicationDocument d = client.convert(hit.path("_source"), MedicationDocument.class);
            OntologyConcept c = byId.get(d.conceptId());
            if (c != null) out.add(MedicationObservation.fromStructured(d.toStructured(), c));
        });
        return out;
    }

    public void forEachMention(String projectKey, List<String> conceptIds, String patientId,
                               Consumer<MentionDocument> consumer) {
        client.scan(indices.mentions(), Queries.project(projectKey).terms("conceptId", conceptIds)
                        .term("patientId", patientId).build(), List.of("mentionId"), null, PAGE,
                hit -> consumer.accept(client.convert(hit.path("_source"), MentionDocument.class)));
    }

    // ------------------------------------------------------------------ helpers

    private static NoteSummary toSummary(JsonNode s, String snippet) {
        return new NoteSummary(s.path("docId").asText(), s.path("sourceId").asText(null), s.path("patientId").asText(),
                parseDate(s.path("date").asText(null)), s.path("noteType").asText(null),
                s.path("extractionStatus").asText(null),
                s.hasNonNull("mentionCount") ? s.get("mentionCount").asInt() : null,
                s.path("extractor").asText(null), snippet, ExtractorLabel.isFallback(s.path("extractor").asText(null)), s.path("error").asText(null));
    }

    private static LocalDate parseDate(String s) {
        if (s == null || s.isBlank() || "null".equals(s)) return null;
        return LocalDate.parse(s.length() > 10 ? s.substring(0, 10) : s);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }
}
