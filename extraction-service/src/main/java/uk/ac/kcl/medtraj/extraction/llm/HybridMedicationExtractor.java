package uk.ac.kcl.medtraj.extraction.llm;

import uk.ac.kcl.medtraj.extraction.ThrottledWarn;

import uk.ac.kcl.medtraj.core.model.Certainty;
import uk.ac.kcl.medtraj.core.model.ClinicalNote;
import uk.ac.kcl.medtraj.core.model.MedicationAction;
import uk.ac.kcl.medtraj.core.model.MedicationMention;
import uk.ac.kcl.medtraj.core.model.SideEffectFinding;
import uk.ac.kcl.medtraj.core.nlp.ConceptMatcher;
import uk.ac.kcl.medtraj.core.nlp.MedicationExtractor;
import uk.ac.kcl.medtraj.core.nlp.Span;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Combines a base extractor (the rules, or medSpaCy plus the rules) with LLM judgements on context. With rules as
 * the base: the rule-based extractor (precise spans, doses, frequencies) with LLM judgements on
 * context: where both find the same medication in the same sentence, the LLM's reading of
 * certainty, action, response, adherence and side effects is preferred; medications found only
 * by the LLM are added. The rule-based result is kept wherever the LLM is silent.
 */
public class HybridMedicationExtractor implements MedicationExtractor {

    private static final ThrottledWarn WARN =
            new ThrottledWarn(org.slf4j.LoggerFactory.getLogger(HybridMedicationExtractor.class), 30_000);

    private final MedicationExtractor rules;
    private final LlmMedicationExtractor llm;

    public HybridMedicationExtractor(MedicationExtractor rules, LlmMedicationExtractor llm) {
        this.rules = rules;
        this.llm = llm;
    }

    @Override
    public String name() {
        return "hybrid(" + rules.name() + "+" + llm.name() + ")";
    }

    @Override
    public List<MedicationMention> extract(ClinicalNote note, ConceptMatcher scope) {
        return extract(note, scope, uk.ac.kcl.medtraj.core.nlp.Vocabulary.BUILT_IN);
    }

    @Override
    public List<MedicationMention> extract(ClinicalNote note, ConceptMatcher scope, uk.ac.kcl.medtraj.core.nlp.Vocabulary vocab) {
        List<MedicationMention> ruleMentions = rules.extract(note, scope, vocab);
        List<MedicationMention> llmMentions;
        try {
            llmMentions = llm.extractWithModel(note, scope, vocab);
        } catch (Exception e) {
            WARN.warn("LLM call failed for note {} ({}); using {} for it", note.docId(), rootMessage(e), rules.name());
            return ruleMentions.stream().map(m -> relabel(m, rules.name() + fallbackSuffix(m) + " (llm-fallback)")).toList();
        }
        List<MedicationMention> out = new ArrayList<>();
        Set<MedicationMention> usedLlm = new HashSet<>();
        for (MedicationMention r : ruleMentions) {
            Span rs = new Span(r.evidenceStart(), r.evidenceEnd());
            MedicationMention match = llmMentions.stream()
                    .filter(l -> !usedLlm.contains(l))
                    .filter(l -> l.conceptId().equals(r.conceptId()))
                    .filter(l -> new Span(l.evidenceStart(), l.evidenceEnd()).overlaps(rs))
                    .findFirst().orElse(null);
            if (match == null) {
                out.add(relabel(r, name() + fallbackSuffix(r)));
                continue;
            }
            usedLlm.add(match);
            MedicationMention merged = merge(r, match);
            out.add(relabel(merged, name() + fallbackSuffix(r)));
        }
        for (MedicationMention l : llmMentions) {
            if (!usedLlm.contains(l)) out.add(relabel(l, name()));
        }
        return out;
    }

    private MedicationMention merge(MedicationMention r, MedicationMention l) {
        MedicationMention.Builder b = r.toBuilder();
        if (l.certainty() != null && l.certainty() != Certainty.CURRENT) b.certainty = l.certainty();
        if (l.action() != null && l.action() != MedicationAction.MENTION) b.action = l.action();
        if (l.response() != null) b.response = l.response();
        if (l.adherence() != null) b.adherence = l.adherence();
        if (l.discontinuationReason() != null) b.discontinuationReason = l.discontinuationReason();
        if (b.dose == null) {
            b.dose = l.dose();
            b.doseValue = l.doseValue();
            b.doseUnit = l.doseUnit();
        }
        if (b.frequency == null) b.frequency = l.frequency();
        if (b.route == null) b.route = l.route();
        Set<String> names = new HashSet<>();
        List<SideEffectFinding> merged = new ArrayList<>();
        for (SideEffectFinding s : l.sideEffects()) if (names.add(s.name())) merged.add(s);
        for (SideEffectFinding s : r.sideEffects()) if (names.add(s.name())) merged.add(s);
        b.sideEffects = merged;
        b.confidence = Math.max(r.confidence(), 0.9);
        b.extractor = name();
        return b.build();
    }

    /** Keeps a base extractor's own fallback visible, e.g. " (medspacy-fallback)" when medSpaCy was unreachable. */
    private static String fallbackSuffix(MedicationMention m) {
        String x = m.extractor();
        int i = x == null ? -1 : x.lastIndexOf(" (");
        return i >= 0 && x.endsWith("-fallback)") ? x.substring(i) : "";
    }

    private static String rootMessage(Throwable e) {
        Throwable t = e;
        while (t.getCause() != null && t.getCause() != t && t.getMessage() == null) t = t.getCause();
        return t.toString();
    }

    private static MedicationMention relabel(MedicationMention m, String extractor) {
        MedicationMention.Builder b = m.toBuilder();
        b.extractor = extractor;
        return b.build();
    }
}
