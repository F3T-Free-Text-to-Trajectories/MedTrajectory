package uk.ac.kcl.medtraj.extraction.medspacy;

import uk.ac.kcl.medtraj.core.model.Adherence;
import uk.ac.kcl.medtraj.core.model.Certainty;
import uk.ac.kcl.medtraj.core.model.DiscontinuationReason;
import uk.ac.kcl.medtraj.core.model.ResponseCategory;
import uk.ac.kcl.medtraj.core.model.SideEffectFinding;
import uk.ac.kcl.medtraj.core.model.ClinicalNote;
import uk.ac.kcl.medtraj.core.model.MedicationAction;
import uk.ac.kcl.medtraj.core.model.MedicationMention;
import uk.ac.kcl.medtraj.core.model.OntologyConcept;
import uk.ac.kcl.medtraj.core.nlp.ClinicalLexicons;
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
        return extract(note, scope, uk.ac.kcl.medtraj.core.nlp.Vocabulary.BUILT_IN);
    }

    @Override
    public List<MedicationMention> extract(ClinicalNote note, ConceptMatcher scope, uk.ac.kcl.medtraj.core.nlp.Vocabulary vocab) {
        List<MedicationMention> ruleMentions = rules.extract(note, scope, vocab);
        List<MedSpacyHit> hits;
        List<MedSpacyFinding> findings;
        try {
            MedSpacyResult r = client.analyse(note.text(), scope.concepts(), vocab);
            hits = r.hits();
            findings = r.findings();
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
        return findings == null ? out : applyFindings(note.text(), out, hits, findings, vocab);
    }

    // ------------------------------------------------------------------ side effects and response from medSpaCy

    private static final java.util.regex.Pattern LIST_JOIN =
            java.util.regex.Pattern.compile("(?i)^[\\s,/&]*(?:and|or|&)?[\\s,/&]*$");
    private static final java.util.regex.Pattern CLAUSE_BREAK = java.util.regex.Pattern.compile(
            "(?i)[;:]|\\b(?:but|however|whereas|although|though|while|whilst)\\b");
    private static final java.util.regex.Pattern PARAGRAPH_BREAK = java.util.regex.Pattern.compile("\\n\\s*\\n");

    /**
     * Side effects and treatment response come from medSpaCy's findings (ConText: negated, historical, someone
     * else's, uncertain or conditional) instead of the rules. Each finding goes to the nearest medication, or list of
     * medications, in its sentence; a finding in a sentence without one goes to the single medication of the sentence
     * just before ("Started olanzapine. Has since gained weight."). Someone else's, uncertain and conditional findings
     * are left out; a negated good or partial response ("has not improved") is no response.
     */
    List<MedicationMention> applyFindings(String text, List<MedicationMention> mentions, List<MedSpacyHit> hits,
                                          List<MedSpacyFinding> findings) {
        return applyFindings(text, mentions, hits, findings, uk.ac.kcl.medtraj.core.nlp.Vocabulary.BUILT_IN);
    }

    List<MedicationMention> applyFindings(String text, List<MedicationMention> mentions, List<MedSpacyHit> hits,
                                          List<MedSpacyFinding> findings, uk.ac.kcl.medtraj.core.nlp.Vocabulary vocab) {
        List<MedicationMention.Builder> bs = new ArrayList<>();
        int[][] sent = new int[mentions.size()][];
        for (int i = 0; i < mentions.size(); i++) {
            MedicationMention m = mentions.get(i);
            MedicationMention.Builder b = m.toBuilder();
            b.sideEffects = new ArrayList<>();
            b.response = null;
            bs.add(b);
            sent[i] = hits.stream().filter(h -> h.start() <= m.start() && m.start() < h.end()).findFirst()
                    .map(h -> new int[]{h.sentenceStart(), h.sentenceEnd()})
                    .orElse(new int[]{m.evidenceStart(), m.evidenceEnd()});
        }
        List<uk.ac.kcl.medtraj.core.nlp.Span> drugs = mentions.stream()
                .map(m -> new uk.ac.kcl.medtraj.core.nlp.Span(m.start(), m.end())).toList();
        for (MedSpacyFinding raw : findings) {
            MedSpacyFinding f = named(text, raw, drugs, vocab);
            if (f == null || f.family() || f.uncertain() || f.hypothetical()) continue;
            ResponseCategory response = null;
            if (!f.isSideEffect()) {
                try {
                    response = ResponseCategory.valueOf(f.value());
                } catch (IllegalArgumentException e) {
                    continue;
                }
                if (f.negated()) {
                    if (response == ResponseCategory.GOOD || response == ResponseCategory.PARTIAL) response = ResponseCategory.NONE;
                    else continue;
                }
            }
            boolean[] carried = new boolean[1];
            for (int i : targetFor(text, f, mentions, bs, sent, carried)) {
                MedicationMention.Builder b = bs.get(i);
                if (f.isSideEffect()) {
                    b.sideEffects.add(new SideEffectFinding(f.value(), f.text(), f.start(), f.end(), f.negated()));
                } else if (rank(response) > rank(b.response)) {
                    b.response = response;
                }
                if (carried[0] && f.sentenceEnd() > b.evidenceEnd) {
                    b.evidenceEnd = f.sentenceEnd();
                    b.evidence = text.substring(b.evidenceStart, b.evidenceEnd).strip();
                    b.confidence = Math.min(b.confidence, 0.6);
                }
            }
        }
        List<MedicationMention> out = new ArrayList<>();
        for (MedicationMention.Builder b : bs) {
            if (b.certainty == Certainty.HYPOTHETICAL || b.certainty == Certainty.NEGATED) b.response = null;
            if (b.action != null && b.action.closesEpisode()) b.discontinuationReason = reasonFor(b);
            out.add(b.build());
        }
        return out;
    }

    /**
     * A side effect the note labels as such but the vocabulary does not know (the service's OTHER finding) gets its
     * name as the rules give it ("Other: blood dyscrasia", or the vocabulary's name); null when the words name a drug
     * or no effect. Other findings are returned as they are.
     */
    private static MedSpacyFinding named(String text, MedSpacyFinding f, List<uk.ac.kcl.medtraj.core.nlp.Span> drugs,
                                         uk.ac.kcl.medtraj.core.nlp.Vocabulary vocab) {
        if (!"OTHER".equals(f.value())) return f;
        return uk.ac.kcl.medtraj.core.nlp.OtherSideEffects.describe(text, f.start(), f.end(), drugs, vocab.sideEffects())
                .map(h -> new MedSpacyFinding("side_effect", h.value(), h.start(), h.end(), h.text(), f.sentenceStart(),
                        f.sentenceEnd(), f.section(), f.negated(), f.hypothetical(), f.historical(), f.family(), f.uncertain()))
                .orElse(null);
    }

    private static List<Integer> targetFor(String text, MedSpacyFinding f, List<MedicationMention> ms,
                                           List<MedicationMention.Builder> bs, int[][] sent, boolean[] carried) {
        List<Integer> same = new ArrayList<>();
        for (int i = 0; i < ms.size(); i++) if (sent[i][0] == f.sentenceStart()) same.add(i);
        if (!same.isEmpty()) {
            // "switched from quetiapine to aripiprazole due to lack of response": after a causal phrase the finding
            // explains why a medication was stopped or switched from, as in the rules
            boolean causal = f.start() > f.sentenceStart()
                    && !ClinicalLexicons.CAUSAL.findAll(text, f.sentenceStart(), f.start()).isEmpty();
            if (causal) {
                List<Integer> closing = same.stream()
                        .filter(i -> bs.get(i).action != null && bs.get(i).action.closesEpisode()).toList();
                if (!closing.isEmpty()) return nearestGroup(text, f, ms, closing).subList(0, 1);
                List<Integer> notOpening = same.stream()
                        .filter(i -> bs.get(i).action == null || !bs.get(i).action.opensEpisode()).toList();
                List<Integer> nearest = nearestGroup(text, f, ms, same);
                boolean nearestOpens = nearest.stream().allMatch(i -> bs.get(i).action != null && bs.get(i).action.opensEpisode());
                if (nearestOpens) return notOpening.isEmpty() ? List.of() : nearestGroup(text, f, ms, notOpening);
                return nearest;
            }
            return nearestGroup(text, f, ms, same);
        }
        // the sentence just before, if it has a single medication (or list) that is current or historical; a denied
        // finding is not carried there ("... other side effects did not include weight gain")
        if (f.negated()) return List.of();
        int prevStart = -1, prevEnd = -1;
        for (int i = 0; i < ms.size(); i++) {
            if (sent[i][1] <= f.sentenceStart() && sent[i][0] > prevStart) {
                prevStart = sent[i][0];
                prevEnd = sent[i][1];
            }
        }
        if (prevStart < 0) return List.of();
        String gap = text.substring(Math.min(prevEnd, f.sentenceStart()), f.sentenceStart());
        if (!gap.isBlank() || PARAGRAPH_BREAK.matcher(text.substring(prevStart, f.sentenceStart())).find()) return List.of();
        List<Integer> prev = new ArrayList<>();
        for (int i = 0; i < ms.size(); i++) if (sent[i][0] == prevStart) prev.add(i);
        List<List<Integer>> groups = groups(text, ms, prev);
        if (groups.size() != 1) return List.of();
        for (int i : groups.get(0)) {
            Certainty c = bs.get(i).certainty;
            if (c != Certainty.CURRENT && c != Certainty.HISTORICAL) return List.of();
        }
        carried[0] = true;
        return groups.get(0);
    }

    /** Medications joined only by commas, "and", "or" or "/" form one group ("olanzapine and risperidone caused ..."). */
    private static List<List<Integer>> groups(String text, List<MedicationMention> ms, List<Integer> idx) {
        List<Integer> sorted = new ArrayList<>(idx);
        sorted.sort(java.util.Comparator.comparingInt(i -> ms.get(i).start()));
        List<List<Integer>> out = new ArrayList<>();
        for (int i : sorted) {
            if (!out.isEmpty()) {
                List<Integer> last = out.get(out.size() - 1);
                MedicationMention p = ms.get(last.get(last.size() - 1)), m = ms.get(i);
                if (p.end() <= m.start() && LIST_JOIN.matcher(text.substring(p.end(), m.start())).matches()) {
                    last.add(i);
                    continue;
                }
            }
            out.add(new ArrayList<>(List.of(i)));
        }
        return out;
    }

    /** The text between a finding and a medication after it says the finding is about that medication. */
    private static final java.util.regex.Pattern POINTS_FORWARD = java.util.regex.Pattern.compile(
            "(?i)^\\s*(?:[\\w-]+\\s+){0,4}?(?:on|from|with|to|of|whilst on|while on|since starting|after starting|"
                    + "caused by|due to|secondary to|associated with|attributed to|related to)\\s*$");

    /**
     * Which medication (or list) in the sentence a finding is about:
     * 1. the one right after it when the words between point forward ("sedation on olanzapine", "good response to
     *    lithium", "no improvement in positive symptoms on clozapine");
     * 2. otherwise the nearest one before it in the same clause ("olanzapine and risperidone caused sedation",
     *    "olanzapine was stopped as ineffective and amisulpride started", "haloperidol, which caused tardive
     *    dyskinesia; now on clozapine");
     * 3. otherwise the nearest.
     */
    private static List<Integer> nearestGroup(String text, MedSpacyFinding f, List<MedicationMention> ms, List<Integer> idx) {
        List<List<Integer>> groups = groups(text, ms, idx);
        List<Integer> left = null, right = null, nearest = List.of();
        int leftEnd = -1, rightStart = Integer.MAX_VALUE, nearestDist = Integer.MAX_VALUE;
        for (List<Integer> g : groups) {
            int gStart = ms.get(g.get(0)).start(), gEnd = ms.get(g.get(g.size() - 1)).end();
            int dist = gEnd <= f.start() ? f.start() - gEnd : gStart >= f.end() ? gStart - f.end() : 0;
            if (dist < nearestDist) {
                nearestDist = dist;
                nearest = g;
            }
            if (gEnd <= f.start() && gEnd > leftEnd && !CLAUSE_BREAK.matcher(text.substring(gEnd, f.start())).find()) {
                leftEnd = gEnd;
                left = g;
            }
            if (gStart >= f.end() && gStart < rightStart) {
                rightStart = gStart;
                right = g;
            }
        }
        if (right != null && POINTS_FORWARD.matcher(text.substring(f.end(), rightStart)).matches()) return right;
        if (left != null) return left;
        return nearest;
    }

    private static int rank(ResponseCategory r) {
        if (r == null) return 0;
        return switch (r) {
            case GOOD -> 1;
            case PARTIAL -> 2;
            case NONE, WORSENING -> 3;
        };
    }

    /** As the rules derive it, from the side effects and response now on the mention. */
    private static DiscontinuationReason reasonFor(MedicationMention.Builder b) {
        if (b.sideEffects.stream().anyMatch(se -> !se.negated())) return DiscontinuationReason.ADVERSE_EFFECT;
        if (b.response != null && b.response.isInadequate()) return DiscontinuationReason.INEFFECTIVE;
        if (b.adherence == Adherence.NON_ADHERENT || b.adherence == Adherence.REFUSED) return DiscontinuationReason.NON_ADHERENCE;
        if (b.discontinuationReason == DiscontinuationReason.PATIENT_CHOICE) return DiscontinuationReason.PATIENT_CHOICE;
        return DiscontinuationReason.UNKNOWN;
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
