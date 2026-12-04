package uk.ac.kcl.medtraj.extraction.medspacy;

import uk.ac.kcl.medtraj.core.model.Certainty;
import uk.ac.kcl.medtraj.core.model.ClinicalNote;
import uk.ac.kcl.medtraj.core.model.MedicationAction;
import uk.ac.kcl.medtraj.core.model.MedicationMention;
import uk.ac.kcl.medtraj.core.model.OntologyConcept;
import uk.ac.kcl.medtraj.core.nlp.ConceptMatcher;
import uk.ac.kcl.medtraj.core.nlp.MedicationExtractor;
import uk.ac.kcl.medtraj.core.nlp.Span;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * medSpaCy decides which drug mentions count and their certainty (ConText: negated, hypothetical, historical,
 * family; Sectionizer: past-medication and family-history sections). The rule-based extractor supplies dose,
 * frequency, route, action, response, adherence and side effects for the same mention. Mentions about a family
 * member are dropped. If the medspacy-service cannot be reached, the note falls back to rules.
 */
public class MedSpacyMedicationExtractor implements MedicationExtractor {

    private static final uk.ac.kcl.medtraj.extraction.ThrottledWarn WARN = new uk.ac.kcl.medtraj.extraction.ThrottledWarn(
            org.slf4j.LoggerFactory.getLogger(MedSpacyMedicationExtractor.class), 30_000);

    private final MedicationExtractor rules;
    private final MedSpacyClient client;

    public MedSpacyMedicationExtractor(MedicationExtractor rules, MedSpacyClient client) {
        this.rules = rules;
        this.client = client;
    }

    @Override
    public String name() {
        return "medspacy+" + rules.name();
    }

    @Override
    public List<MedicationMention> extract(ClinicalNote note, ConceptMatcher scope) {
        List<MedicationMention> ruleMentions = rules.extract(note, scope);
        List<MedSpacyHit> hits;
        try {
            hits = client.extract(note.text(), scope.concepts());
        } catch (Exception e) {
            WARN.warn("medspacy-service call failed for note {} ({}); using rules for it", note.docId(), e.toString());
            return ruleMentions.stream().map(m -> relabel(m, rules.name() + " (medspacy-fallback)")).toList();
        }
        List<MedicationMention> out = new ArrayList<>();
        Set<MedicationMention> used = new HashSet<>();
        for (MedSpacyHit h : hits) {
            Span hs = new Span(h.start(), h.end());
            MedicationMention match = ruleMentions.stream()
                    .filter(r -> !used.contains(r))
                    .filter(r -> r.conceptId().equals(h.conceptId()))
                    .filter(r -> new Span(r.start(), r.end()).overlaps(hs))
                    .findFirst().orElse(null);
            if (match != null) used.add(match);
            if (h.family()) continue;
            if (match != null) {
                out.add(apply(match.toBuilder(), h));
            } else {
                OntologyConcept c = scope.byId(h.conceptId()).orElse(null);
                if (c != null) out.add(fromHit(note.text(), c, h));
            }
        }
        // Mentions the rules found but medSpaCy's tokeniser did not (e.g. very short synonyms) keep the rules' reading
        for (MedicationMention r : ruleMentions) {
            if (!used.contains(r)) out.add(relabel(r, name()));
        }
        out.sort((a, b) -> Integer.compare(a.start(), b.start()));
        return out;
    }

    static Certainty certainty(MedSpacyHit h) {
        if (h.negated()) return Certainty.NEGATED;
        if (h.hypothetical()) return Certainty.HYPOTHETICAL;
        if (h.historical()) return Certainty.HISTORICAL;
        return Certainty.CURRENT;
    }

    private MedicationMention apply(MedicationMention.Builder b, MedSpacyHit h) {
        b.certainty = certainty(h);
        if (b.certainty == Certainty.HYPOTHETICAL || b.certainty == Certainty.NEGATED) b.response = null;
        b.extractor = name();
        return b.build();
    }

    private MedicationMention fromHit(String text, OntologyConcept c, MedSpacyHit h) {
        MedicationMention.Builder b = MedicationMention.builder();
        b.conceptId = c.id();
        b.conceptName = c.name();
        b.drugClass = c.drugClass();
        b.matchedText = text.substring(h.start(), h.end());
        b.start = h.start();
        b.end = h.end();
        b.evidenceStart = h.sentenceStart();
        b.evidenceEnd = h.sentenceEnd();
        b.evidence = text.substring(h.sentenceStart(), h.sentenceEnd()).strip();
        b.action = MedicationAction.MENTION;
        b.sideEffects = List.of();
        b.confidence = 0.6;
        return apply(b, h);
    }

    private static MedicationMention relabel(MedicationMention m, String extractor) {
        MedicationMention.Builder b = m.toBuilder();
        b.extractor = extractor;
        return b.build();
    }
}
