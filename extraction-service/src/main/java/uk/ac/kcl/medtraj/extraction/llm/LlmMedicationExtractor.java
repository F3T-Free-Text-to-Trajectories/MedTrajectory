package uk.ac.kcl.medtraj.extraction.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import uk.ac.kcl.medtraj.core.model.Adherence;
import uk.ac.kcl.medtraj.core.model.Certainty;
import uk.ac.kcl.medtraj.core.model.ClinicalNote;
import uk.ac.kcl.medtraj.core.model.DiscontinuationReason;
import uk.ac.kcl.medtraj.core.model.MedicationAction;
import uk.ac.kcl.medtraj.core.model.MedicationMention;
import uk.ac.kcl.medtraj.core.model.OntologyConcept;
import uk.ac.kcl.medtraj.core.model.ResponseCategory;
import uk.ac.kcl.medtraj.core.model.SideEffectFinding;
import uk.ac.kcl.medtraj.core.nlp.OtherSideEffects;
import uk.ac.kcl.medtraj.core.nlp.ConceptMatcher;
import uk.ac.kcl.medtraj.core.nlp.ConceptMatcher.ConceptHit;
import uk.ac.kcl.medtraj.core.nlp.Hit;
import uk.ac.kcl.medtraj.core.nlp.MedicationExtractor;
import uk.ac.kcl.medtraj.core.nlp.Span;
import uk.ac.kcl.medtraj.core.nlp.TextSegmenter;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * LLM-based extraction. The model is asked for strict JSON describing each in-scope medication
 * mention; every result is then grounded back in the source text (drug normalised against the
 * project ontology, evidence sentence and offsets located in the note) so that outputs remain
 * verifiable. Anything that cannot be grounded is discarded. On model errors the transparent
 * rule-based extractor is used instead.
 */
@Slf4j
public class LlmMedicationExtractor implements MedicationExtractor {

    private static final uk.ac.kcl.medtraj.extraction.ThrottledWarn WARN =
            new uk.ac.kcl.medtraj.extraction.ThrottledWarn(log, 30_000);

    static final String SYSTEM_PROMPT = """
            You are a clinical information extraction system for de-identified UK mental health records.
            Extract every mention of the IN-SCOPE MEDICATIONS listed by the user from the clinical note.
            Do not add medications that are not in the list. Do not infer anything that is not written.

            Return only a JSON object of the form:
            {"medications": [
              {"drug": "name exactly as written in the note",
               "evidence": "the full sentence from the note containing the mention, copied verbatim",
               "dose": "e.g. 10mg or null",
               "frequency": "e.g. at night, twice daily, monthly, or null",
               "route": "oral | depot / LAI | intramuscular | sublingual | null",
               "action": "START | STOP | INCREASE | DECREASE | CONTINUE | SWITCH_FROM | SWITCH_TO | MENTION",
               "certainty": "CURRENT | HISTORICAL | HYPOTHETICAL | NEGATED",
               "response": "GOOD | PARTIAL | NONE | WORSENING | null",
               "adherence": "ADHERENT | NON_ADHERENT | REFUSED | null",
               "discontinuation_reason": "ADVERSE_EFFECT | INEFFECTIVE | NON_ADHERENCE | PATIENT_CHOICE | UNKNOWN | null",
               "side_effects": [{"name": "side effect", "negated": false}]}
            ]}

            Definitions:
            - action: what the note says happened to this medication on this occasion. SWITCH_FROM is the
              medication being replaced and SWITCH_TO the replacement. MENTION when no change is described.
            - certainty: HISTORICAL for past use, HYPOTHETICAL for plans, options or discussions not yet acted on,
              NEGATED when the patient is not taking it or declined it. A drug listed under allergies or adverse
              reactions ("Drug allergies: haloperidol - EPSE") was taken before: HISTORICAL, with the reaction as
              a side effect. A drug the patient only asks about or asks to start ("wants to stop lithium and try
              lamotrigine" for lamotrigine) and one named for comparison, general knowledge or discussion ("a side
              effect associated with clozapine", "unlike olanzapine") is HYPOTHETICAL. A drug the patient asks to stop
              or reduce ("requesting to stop lithium") is still taken: CURRENT, action MENTION. Judge each mention on
              its own sentence:
              a list of past treatments ("has been treated with X, Y and Z over the years") is HISTORICAL, even for a
              drug that is current elsewhere in the note; "currently on 2.5mg X, previously on 5mg" is CURRENT, because
              the earlier dose does not make the current mention historical. A mention describing an event the note
              places a month or more in the past ("at the end of last year she reduced her citalopram", "in 2019 he was
              switched to aripiprazole") is HISTORICAL, unless the same sentence says the patient is currently on it.
              Report each mention separately.
            - side_effects belong to the mention they are attributed to: an effect of a past medication goes on that
              HISTORICAL mention, not on a current one.
            - response: the documented treatment response attributed to this medication (NONE includes
              persistent symptoms despite treatment; WORSENING includes relapse).
            - discontinuation_reason: only when the action is STOP or SWITCH_FROM.
            - side_effects: adverse effects attributed to this medication; negated=true when explicitly denied.
            If there are no in-scope medications, return {"medications": []}.
            """;

    private final LlmClient client;
    private final MedicationExtractor fallback;
    private final ObjectMapper mapper = new ObjectMapper();
    private final int maxChars;

    public LlmMedicationExtractor(LlmClient client, MedicationExtractor fallback) {
        this(client, fallback, 6000);
    }

    public LlmMedicationExtractor(LlmClient client, MedicationExtractor fallback, int maxChars) {
        this.client = client;
        this.fallback = fallback;
        this.maxChars = maxChars;
    }

    @Override
    public String name() {
        return "llm:" + client.modelName();
    }

    @Override
    public List<MedicationMention> extract(ClinicalNote note, ConceptMatcher scope) {
        return extract(note, scope, uk.ac.kcl.medtraj.core.nlp.Vocabulary.BUILT_IN);
    }

    @Override
    public List<MedicationMention> extract(ClinicalNote note, ConceptMatcher scope, uk.ac.kcl.medtraj.core.nlp.Vocabulary vocab) {
        if (scope.isEmpty() || note.text().isBlank()) return List.of();
        // Skip the model call when no in-scope medication is named at all.
        if (scope.find(note.text()).isEmpty()) return List.of();
        try {
            return extractWithModel(note, scope, vocab);
        } catch (Exception e) {
            WARN.warn("LLM call failed for note {} ({}); using rule-based fallback for it", note.docId(), e.toString());
            return fallback.extract(note, scope, vocab).stream().map(m -> {
                MedicationMention.Builder b = m.toBuilder();
                b.extractor = m.extractor() + " (llm-fallback)";
                return b.build();
            }).toList();
        }
    }

    List<MedicationMention> extractWithModel(ClinicalNote note, ConceptMatcher scope) throws Exception {
        return extractWithModel(note, scope, uk.ac.kcl.medtraj.core.nlp.Vocabulary.BUILT_IN);
    }

    /** The model's reading of the note; side-effect names are mapped onto {@code vocab}. */
    List<MedicationMention> extractWithModel(ClinicalNote note, ConceptMatcher scope, uk.ac.kcl.medtraj.core.nlp.Vocabulary vocab) throws Exception {
        String text = note.text();
        List<MedicationMention> out = new ArrayList<>();
        Map<String, Integer> occurrence = new HashMap<>();
        for (Span chunk : chunks(text)) {
            String chunkText = text.substring(chunk.start(), chunk.end());
            if (scope.find(chunkText).isEmpty()) continue;
            String content = client.complete(SYSTEM_PROMPT, userPrompt(note, chunkText, scope));
            JsonNode root = mapper.readTree(stripFences(content));
            JsonNode items = root.isArray() ? root : root.path("medications");
            for (JsonNode item : items) {
                ground(item, text, chunk, scope, occurrence, vocab).ifPresent(out::add);
            }
        }
        return out;
    }

    static String userPrompt(ClinicalNote note, String chunkText, ConceptMatcher scope) {
        StringBuilder sb = new StringBuilder("IN-SCOPE MEDICATIONS (name: synonyms):\n");
        for (OntologyConcept c : scope.concepts()) {
            sb.append("- ").append(c.name());
            if (!c.synonyms().isEmpty()) sb.append(": ").append(String.join(", ", c.synonyms()));
            sb.append('\n');
        }
        sb.append("\nNOTE DATE: ").append(note.date()).append("\nNOTE TYPE: ").append(note.noteType())
                .append("\n\nCLINICAL NOTE:\n\"\"\"\n").append(chunkText).append("\n\"\"\"\n");
        return sb.toString();
    }

    /** Converts one model item into a mention anchored in the note text, or empty if it cannot be grounded. */
    Optional<MedicationMention> ground(JsonNode item, String text, Span chunk, ConceptMatcher scope,
                                       Map<String, Integer> occurrence) {
        return ground(item, text, chunk, scope, occurrence, uk.ac.kcl.medtraj.core.nlp.Vocabulary.BUILT_IN);
    }

    Optional<MedicationMention> ground(JsonNode item, String text, Span chunk, ConceptMatcher scope,
                                       Map<String, Integer> occurrence, uk.ac.kcl.medtraj.core.nlp.Vocabulary vocab) {
        String drug = item.path("drug").asText("");
        Optional<OntologyConcept> concept = scope.normaliseDrug(drug);
        if (concept.isEmpty()) return Optional.empty();
        OntologyConcept c = concept.get();

        Span evidence = locate(text, chunk, item.path("evidence").asText(""));
        ConceptHit hit = null;
        if (evidence != null) {
            hit = scope.find(text, evidence.start(), evidence.end()).stream()
                    .filter(h -> h.concept().id().equals(c.id())).findFirst().orElse(null);
        }
        if (hit == null) {
            // Fall back to the n-th occurrence of this concept within the chunk.
            List<ConceptHit> hits = scope.find(text, chunk.start(), chunk.end()).stream()
                    .filter(h -> h.concept().id().equals(c.id())).toList();
            if (hits.isEmpty()) return Optional.empty();
            int n = occurrence.merge(c.id(), 1, Integer::sum) - 1;
            hit = hits.get(Math.min(n, hits.size() - 1));
            evidence = sentenceAround(text, hit.span());
        }

        MedicationMention.Builder b = MedicationMention.builder();
        b.conceptId = c.id();
        b.conceptName = c.name();
        b.drugClass = c.drugClass();
        b.matchedText = hit.text();
        b.start = hit.start();
        b.end = hit.end();
        b.evidence = text.substring(evidence.start(), evidence.end());
        b.evidenceStart = evidence.start();
        b.evidenceEnd = evidence.end();
        b.dose = textOrNull(item, "dose");
        if (b.dose != null) {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d+(?:\\.\\d+)?)\\s?([a-zA-Z]+)").matcher(b.dose);
            if (m.find()) {
                b.doseValue = Double.parseDouble(m.group(1));
                b.doseUnit = m.group(2).toLowerCase(Locale.ROOT);
            }
        }
        b.frequency = textOrNull(item, "frequency");
        b.route = textOrNull(item, "route");
        b.action = enumOrNull(item, "action", MedicationAction.class);
        b.certainty = enumOrNull(item, "certainty", Certainty.class);
        b.response = enumOrNull(item, "response", ResponseCategory.class);
        b.adherence = enumOrNull(item, "adherence", Adherence.class);
        b.discontinuationReason = enumOrNull(item, "discontinuation_reason", DiscontinuationReason.class);
        if (b.action != null && !b.action.closesEpisode()) b.discontinuationReason = null;
        for (JsonNode se : item.path("side_effects")) {
            String name = se.isTextual() ? se.asText() : se.path("name").asText("");
            if (name.isBlank()) continue;
            boolean negated = se.path("negated").asBoolean(false);
            b.sideEffects.add(groundSideEffect(text, evidence, name, negated, vocab));
        }
        b.confidence = 0.85;
        b.extractor = name();
        return Optional.of(b.build());
    }

    private static SideEffectFinding groundSideEffect(String text, Span evidence, String name, boolean negated,
                                                      uk.ac.kcl.medtraj.core.nlp.Vocabulary vocab) {
        List<Hit<String>> canon = vocab.sideEffects().findAll(name);
        // one the vocabulary does not know is recorded as the rules and medSpaCy record it: "Other: blood dyscrasia"
        String canonical = canon.isEmpty() ? OtherSideEffects.name(name, vocab.sideEffects()).orElse(OtherSideEffects.PREFIX + name.trim().toLowerCase(Locale.ROOT))
                : canon.get(0).value();
        String evidenceText = text.substring(evidence.start(), evidence.end()).toLowerCase(Locale.ROOT);
        int i = evidenceText.indexOf(name.trim().toLowerCase(Locale.ROOT));
        if (i >= 0) {
            int s = evidence.start() + i;
            return new SideEffectFinding(canonical, text.substring(s, s + name.trim().length()), s,
                    s + name.trim().length(), negated);
        }
        List<Hit<String>> inText = vocab.sideEffects().findAll(text, evidence.start(), evidence.end()).stream()
                .filter(h -> h.value().equals(canonical)).toList();
        if (!inText.isEmpty()) {
            Hit<String> h = inText.get(0);
            return new SideEffectFinding(canonical, h.text(), h.start(), h.end(), negated);
        }
        return new SideEffectFinding(canonical, name, evidence.start(), evidence.end(), negated);
    }

    /** Finds the model's evidence sentence in the text (exact, then whitespace/case-insensitive). */
    static Span locate(String text, Span chunk, String evidence) {
        String ev = evidence == null ? "" : evidence.strip();
        if (ev.length() < 4) return null;
        int i = text.indexOf(ev, chunk.start());
        if (i >= 0 && i < chunk.end()) return new Span(i, i + ev.length());
        String pattern = "(?i)" + java.util.Arrays.stream(ev.split("\\s+"))
                .map(java.util.regex.Pattern::quote).reduce((a, b) -> a + "\\s+" + b).orElse("");
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(pattern).matcher(text);
        m.region(chunk.start(), chunk.end());
        return m.find() ? new Span(m.start(), m.end()) : null;
    }

    private static Span sentenceAround(String text, Span hit) {
        for (Span s : TextSegmenter.sentences(text)) {
            if (s.start() <= hit.start() && s.end() >= hit.end()) return s;
        }
        return hit;
    }

    /** Sentence-aligned chunks no longer than maxChars (a single long sentence becomes its own chunk). */
    List<Span> chunks(String text) {
        if (text.length() <= maxChars) return List.of(new Span(0, text.length()));
        List<Span> out = new ArrayList<>();
        int start = -1;
        int end = -1;
        for (Span s : TextSegmenter.sentences(text)) {
            if (start < 0) {
                start = s.start();
                end = s.end();
            } else if (s.end() - start > maxChars) {
                out.add(new Span(start, end));
                start = s.start();
                end = s.end();
            } else {
                end = s.end();
            }
        }
        if (start >= 0) out.add(new Span(start, end));
        return out;
    }

    static String stripFences(String content) {
        String c = content == null ? "" : content.strip();
        if (c.startsWith("```")) {
            int first = c.indexOf('\n');
            int last = c.lastIndexOf("```");
            if (first > 0 && last > first) c = c.substring(first + 1, last);
        }
        return c.isBlank() ? "{\"medications\":[]}" : c;
    }

    private static String textOrNull(JsonNode item, String field) {
        JsonNode n = item.get(field);
        if (n == null || n.isNull()) return null;
        String s = n.asText("").strip();
        return s.isEmpty() || s.equalsIgnoreCase("null") || s.equalsIgnoreCase("none") ? null : s;
    }

    private static <E extends Enum<E>> E enumOrNull(JsonNode item, String field, Class<E> type) {
        String s = textOrNull(item, field);
        if (s == null) return null;
        try {
            return Enum.valueOf(type, s.toUpperCase(Locale.ROOT).replace(' ', '_').replace('-', '_'));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

}
