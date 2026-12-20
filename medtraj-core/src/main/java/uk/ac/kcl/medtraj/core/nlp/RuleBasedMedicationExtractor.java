package uk.ac.kcl.medtraj.core.nlp;

import uk.ac.kcl.medtraj.core.model.Adherence;
import uk.ac.kcl.medtraj.core.model.Certainty;
import uk.ac.kcl.medtraj.core.model.ClinicalNote;
import uk.ac.kcl.medtraj.core.model.DiscontinuationReason;
import uk.ac.kcl.medtraj.core.model.MedicationAction;
import uk.ac.kcl.medtraj.core.model.MedicationMention;
import uk.ac.kcl.medtraj.core.model.ResponseCategory;
import uk.ac.kcl.medtraj.core.model.SideEffectFinding;
import uk.ac.kcl.medtraj.core.nlp.ConceptMatcher.ConceptHit;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static uk.ac.kcl.medtraj.core.nlp.ClinicalLexicons.*;

/**
 * Transparent, deterministic extractor used as the baseline and as the fallback when no
 * LLM is configured. It links contextual cues (actions, responses, side effects, doses,
 * certainty) to the nearest medication mention, treating clause delimiters as barriers and
 * keeping coordinated lists ("olanzapine and sertraline were continued") together.
 */
public final class RuleBasedMedicationExtractor implements MedicationExtractor {

    public static final String NAME = "rules-v1";

    private static final Pattern DOSE_PARTS = Pattern.compile("(\\d+(?:\\.\\d+)?)\\s?([a-zA-Z]+)");
    private static final Pattern FROM_BEFORE = Pattern.compile("(?i)\\bfrom\\b[^,;]{0,30}$");
    private static final Pattern TO_BEFORE = Pattern.compile("(?i)\\b(?:to|onto|with|by)\\b[^,;]{0,30}$");
    private static final Pattern LIST_JOINER = Pattern.compile("(?i)^[\\s,/&+]*(?:(?:and|or|plus|&)\\b)?[\\s,/]*$");
    private static final Pattern PARENS = Pattern.compile("\\([^)]*\\)");
    private static final Pattern BRAND_IN_PARENS = Pattern.compile("^\\s*[(/]\\s*$");

    private static final int STRONG_PENALTY = 1000;
    private static final int WEAK_PENALTY = 30;
    private static final int DOSE_WINDOW = 45;

    private static final Map<MedicationAction, Integer> ACTION_PRIORITY = new EnumMap<>(Map.of(
            MedicationAction.STOP, 5,
            MedicationAction.START, 4,
            MedicationAction.INCREASE, 3,
            MedicationAction.DECREASE, 3,
            MedicationAction.CONTINUE, 1,
            MedicationAction.MENTION, 0));

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public List<MedicationMention> extract(ClinicalNote note, ConceptMatcher scope) {
        return extract(note, scope, Vocabulary.BUILT_IN);
    }

    @Override
    public List<MedicationMention> extract(ClinicalNote note, ConceptMatcher scope, Vocabulary vocab) {
        String text = note.text();
        List<MedicationMention.Builder> all = new ArrayList<>();
        MedicationMention.Builder carry = null;
        int carryEnd = -1;

        for (Span sentence : TextSegmenter.sentences(text)) {
            List<ConceptHit> hits = dropBrandRepeats(scope.find(text, sentence.start(), sentence.end()), text);
            if (hits.isEmpty()) {
                // Outcome described in the sentence after an unambiguous mention
                // ("Started olanzapine 10mg. Has since gained 6kg in weight.").
                if (carry != null && !TextSegmenter.paragraphBreakBetween(text, carryEnd, sentence.start())) {
                    attachCarriedOutcomes(text, sentence, carry, vocab);
                }
                carry = null;
                continue;
            }
            List<MedicationMention.Builder> builders = processSentence(text, sentence, hits, vocab);
            all.addAll(builders);
            boolean single = builders.size() == 1 && (builders.get(0).certainty == Certainty.CURRENT
                    || builders.get(0).certainty == Certainty.HISTORICAL);
            carry = single ? builders.get(0) : null;
            carryEnd = sentence.end();
        }
        return all.stream().map(MedicationMention.Builder::build).toList();
    }

    // ------------------------------------------------------------------------------------

    /** The vocabulary's side effects in the sentence, and those the note labels as side effects ("Other: ..."). */
    private static List<Hit<String>> sideEffectHits(String text, Span s, List<Span> drugs, Vocabulary vocab) {
        List<Hit<String>> all = new ArrayList<>(vocab.sideEffects().findAll(text, s.start(), s.end()));
        for (Hit<String> o : OtherSideEffects.find(text, s.start(), s.end(), drugs, vocab.sideEffects())) {
            if (all.stream().noneMatch(h -> h.span().overlaps(o.span()))) all.add(o);
        }
        all.sort(java.util.Comparator.comparingInt(Hit::start));
        return all;
    }

    private List<MedicationMention.Builder> processSentence(String text, Span s, List<ConceptHit> hits, Vocabulary vocab) {
        SentenceContext ctx = new SentenceContext(text, s, hits);

        // Side effects (with negation); used both for attachment and to suppress action cues
        // inside them ("increased appetite" is not a dose increase).
        List<Hit<String>> seHits = sideEffectHits(text, s, hits.stream().map(ConceptHit::span).toList(), vocab);

        // Actions
        List<Hit<MedicationAction>> actionHits = ACTIONS.findAll(text, s.start(), s.end()).stream()
                .filter(a -> seHits.stream().noneMatch(se -> se.span().overlaps(a.span())))
                .toList();
        boolean[] switchLabelled = new boolean[hits.size()];
        for (Hit<MedicationAction> a : actionHits) {
            if (isSwitchCue(a)) labelSwitch(ctx, a, switchLabelled);
        }
        int[] bestPriority = new int[hits.size()];
        for (Hit<MedicationAction> a : actionHits) {
            if (isSwitchCue(a)) continue;
            for (int i : ctx.nearestGroup(a.span())) {
                if (switchLabelled[i]) continue;
                int p = ACTION_PRIORITY.getOrDefault(a.value(), 0);
                if (p > bestPriority[i]) {
                    bestPriority[i] = p;
                    ctx.builders.get(i).action = a.value();
                }
            }
        }

        // Dose, frequency, route: nearest single mention, preferring the one to the left.
        // In a change "from 60 mg to 40 mg" the dose is the new one.
        List<Hit<String>> doses = DOSES.findAll(text, s.start(), s.end());
        for (int k = 0; k < doses.size(); k++) {
            Hit<String> d = doses.get(k);
            if (k + 1 < doses.size() && isChangeFrom(text, s, d, doses.get(k + 1))) continue;
            MedicationMention.Builder b = ctx.attributeTarget(d.span());
            if (b != null && b.dose == null) {
                setDose(b, d.text());
                if (k > 0 && isChangeFrom(text, s, doses.get(k - 1), d)) directionOfChange(b, doses.get(k - 1).text(), d.text());
            }
        }
        for (Hit<String> f : FREQUENCIES.findAll(text, s.start(), s.end())) {
            MedicationMention.Builder b = ctx.attributeTarget(f.span());
            if (b != null && b.frequency == null) b.frequency = f.value();
        }
        for (Hit<String> r : ROUTES.findAll(text, s.start(), s.end())) {
            MedicationMention.Builder b = ctx.nearestMention(r.span(), ctx.allIndexes());
            if (b != null && b.route == null && r.span().distanceTo(new Span(b.start, b.end)) <= DOSE_WINDOW) {
                b.route = r.value();
            }
        }

        // Certainty / temporality
        for (Hit<Certainty> c : CERTAINTY.findAll(text, s.start(), s.end())) {
            for (int i : ctx.nearestGroup(c.span())) {
                MedicationMention.Builder b = ctx.builders.get(i);
                if (rank(c.value()) > rank(b.certainty)) b.certainty = c.value();
            }
        }

        // A past time frame covers every medication in its clause
        for (Hit<Certainty> c : PAST_TIME_FRAME.findAll(text, s.start(), s.end())) {
            for (int i : ctx.indexesIn(ctx.segmentOf(c.span()))) {
                MedicationMention.Builder b = ctx.builders.get(i);
                if (rank(c.value()) > rank(b.certainty)) b.certainty = c.value();
            }
        }

        // Directional hypothetical cues: the next medication in the clause, or the one just before
        for (Hit<Certainty> c : HYPOTHETICAL_BEFORE_DRUG.findAll(text, s.start(), s.end())) {
            ctx.raiseGroup(ctx.nextInClause(c.span()), c.value());
        }
        for (Hit<Certainty> c : COMPARISON_BEFORE_DRUG.findAll(text, s.start(), s.end())) {
            int i = ctx.nextInClause(c.span());                 // that drug only, not the list it starts
            if (i >= 0 && rank(c.value()) > rank(ctx.builders.get(i).certainty)) ctx.builders.get(i).certainty = c.value();
        }
        for (Hit<Certainty> c : HYPOTHETICAL_AFTER_DRUG.findAll(text, s.start(), s.end())) {
            ctx.raiseGroup(ctx.previousInClause(c.span()), c.value());
        }
        // "?sulpiride" / "? sulpiride": a queried medication
        for (int i = 0; i < hits.size(); i++) {
            if (isQueried(text, s, hits.get(i))) ctx.raiseGroup(i, Certainty.HYPOTHETICAL);
        }

        // "currently on 2.5mg aripiprazole and was previously on 5mg": an explicit present-tense cue right before
        // the medication keeps it current, unless a history cue sits between the two
        List<Hit<Certainty>> historyCues = new ArrayList<>(CERTAINTY.findAll(text, s.start(), s.end()).stream()
                .filter(c -> c.value() == Certainty.HISTORICAL).toList());
        historyCues.addAll(PAST_TIME_FRAME.findAll(text, s.start(), s.end()));
        for (Hit<Certainty> c : CURRENT_BEFORE_DRUG.findAll(text, s.start(), s.end())) {
            int i = ctx.nextInClause(c.span());
            if (i < 0) continue;
            int drugStart = hits.get(i).start();
            boolean historyBetween = historyCues.stream()
                    .anyMatch(h -> h.span().start() >= c.span().end() && h.span().end() <= drugStart);
            MedicationMention.Builder b = ctx.builders.get(i);
            if (!historyBetween && b.certainty == Certainty.HISTORICAL) b.certainty = Certainty.CURRENT;
        }

        // A concept mentioned twice in one sentence shares a negated/hypothetical status
        // ("Clozapine was offered; he declined clozapine").
        for (MedicationMention.Builder b : ctx.builders) {
            if (b.certainty != null && b.certainty != Certainty.CURRENT) continue;
            if (b.action != null && b.action != MedicationAction.MENTION) continue;
            ctx.builders.stream()
                    .filter(o -> o != b && o.conceptId.equals(b.conceptId) && o.certainty != null
                            && o.certainty != Certainty.CURRENT && o.certainty != Certainty.HISTORICAL)
                    .findFirst()
                    .ifPresent(o -> b.certainty = o.certainty);
        }

        // Adherence
        for (Hit<Adherence> a : ADHERENCE.findAll(text, s.start(), s.end())) {
            for (int i : ctx.nearestGroup(a.span())) {
                MedicationMention.Builder b = ctx.builders.get(i);
                if (b.adherence == null || b.adherence == Adherence.ADHERENT) b.adherence = a.value();
            }
        }

        // Treatment response (conditional phrases such as "if no response" are not documented responses)
        for (Hit<ResponseCategory> r : vocab.responses().findAll(text, s.start(), s.end())) {
            if (isConditional(text, s, r.span())) continue;
            MedicationMention.Builder b = ctx.outcomeTarget(r.span());
            if (b != null && rank(r.value()) > rank(b.response)) b.response = r.value();
        }

        // Side effects
        for (Hit<String> se : seHits) {
            boolean negated = NegationDetector.isNegated(text, s, se.span());
            MedicationMention.Builder b = ctx.outcomeTarget(se.span());
            if (b != null) b.sideEffects.add(new SideEffectFinding(se.value(), se.text(), se.start(), se.end(), negated));
        }

        // Reasons for stopping / switching
        boolean patientChoice = !PATIENT_CHOICE.findAll(text, s.start(), s.end()).isEmpty();
        for (MedicationMention.Builder b : ctx.builders) {
            if (b.action != null && b.action.closesEpisode()) {
                b.discontinuationReason = reasonFor(b, patientChoice);
            }
            if (b.certainty == null) b.certainty = Certainty.CURRENT;
            // A medication that is only planned, offered or declined has no documented response to it.
            if (b.certainty == Certainty.HYPOTHETICAL || b.certainty == Certainty.NEGATED) b.response = null;
            if (b.action == null) b.action = MedicationAction.MENTION;
            if (hits.size() > 1) b.confidence = Math.min(b.confidence, 0.8);
        }
        return ctx.builders;
    }

    private static final Pattern CONDITIONAL_BEFORE =
            Pattern.compile("(?i)\\b(?:if|unless|should there be|in case of|in the event of)\\s+(?:\\w+\\s+){0,2}$");

    /** True when the cue is introduced by a conditional ("if no response", "unless settled"). */
    private static boolean isConditional(String text, Span sentence, Span cue) {
        int from = Math.max(sentence.start(), cue.start() - 40);
        return CONDITIONAL_BEFORE.matcher(text.substring(from, cue.start())).find();
    }

    /** A "?" directly before the drug name, not ending a preceding word ("?sulpiride", "? depot"). */
    private static boolean isQueried(String text, Span sentence, ConceptHit h) {
        int i = h.start() - 1;
        while (i >= sentence.start() && text.charAt(i) == ' ') i--;
        if (i < sentence.start() || text.charAt(i) != '?') return false;
        return i == sentence.start() || !Character.isLetterOrDigit(text.charAt(i - 1));
    }

    private static DiscontinuationReason reasonFor(MedicationMention.Builder b, boolean patientChoice) {
        boolean adverse = b.sideEffects.stream().anyMatch(se -> !se.negated());
        if (adverse) return DiscontinuationReason.ADVERSE_EFFECT;
        if (b.response != null && b.response.isInadequate()) return DiscontinuationReason.INEFFECTIVE;
        if (b.adherence == Adherence.NON_ADHERENT || b.adherence == Adherence.REFUSED) {
            return DiscontinuationReason.NON_ADHERENCE;
        }
        if (patientChoice) return DiscontinuationReason.PATIENT_CHOICE;
        return DiscontinuationReason.UNKNOWN;
    }

    /** Label SWITCH_FROM / SWITCH_TO for mentions in the same clause segment as a switch cue. */
    private static void labelSwitch(SentenceContext ctx, Hit<MedicationAction> cue, boolean[] labelled) {
        Span seg = ctx.segmentOf(cue.span());
        List<Integer> inSeg = ctx.indexesIn(seg);
        if (inSeg.isEmpty()) inSeg = ctx.allIndexes();
        MedicationAction[] labels = new MedicationAction[inSeg.size()];
        int prevEnd = seg.start();
        for (int k = 0; k < inSeg.size(); k++) {
            ConceptHit h = ctx.hits.get(inSeg.get(k));
            String prefix = ctx.text.substring(Math.min(prevEnd, h.start()), h.start());
            if (FROM_BEFORE.matcher(prefix).find()) labels[k] = MedicationAction.SWITCH_FROM;
            else if (TO_BEFORE.matcher(prefix).find()) labels[k] = MedicationAction.SWITCH_TO;
            prevEnd = h.end();
        }
        if (inSeg.size() == 1 && labels[0] == null) {
            labels[0] = cue.start() < ctx.hits.get(inSeg.get(0)).start()
                    ? MedicationAction.SWITCH_TO : MedicationAction.SWITCH_FROM;
        }
        int firstTo = -1, lastFrom = -1;
        for (int k = 0; k < labels.length; k++) {
            if (labels[k] == MedicationAction.SWITCH_TO && firstTo < 0) firstTo = k;
            if (labels[k] == MedicationAction.SWITCH_FROM) lastFrom = k;
        }
        for (int k = 0; k < labels.length; k++) {
            if (labels[k] != null) continue;
            if (firstTo >= 0 && k < firstTo) labels[k] = MedicationAction.SWITCH_FROM;
            else if (lastFrom >= 0 && k > lastFrom) labels[k] = MedicationAction.SWITCH_TO;
        }
        if (labels.length > 1 && labels[0] == null && labels[labels.length - 1] == null) {
            labels[0] = MedicationAction.SWITCH_FROM;
            labels[labels.length - 1] = MedicationAction.SWITCH_TO;
        }
        for (int k = 0; k < labels.length; k++) {
            if (labels[k] == null) continue;
            int idx = inSeg.get(k);
            ctx.builders.get(idx).action = labels[k];
            labelled[idx] = true;
        }
    }

    private static final Pattern DOSE_FROM_BEFORE = Pattern.compile("(?i)\\bfrom\\s*$");
    private static final Pattern TO_BETWEEN = Pattern.compile("(?i)^\\s*(?:to|down to|up to|->|→)\\s*$");
    private static final Pattern DOSE_REFERENCE = Pattern.compile("(?i)\\b(?:the|her|his|their|this|that|its) (?:dose|dosage)\\b|\\bdose (?:was|is|has been)\\b");

    /** "from 60 mg to 40 mg": {@code first} is the old dose of a change to {@code second}. */
    private static boolean isChangeFrom(String text, Span s, Hit<String> first, Hit<String> second) {
        String before = text.substring(Math.max(s.start(), first.start() - 12), first.start());
        String between = text.substring(first.end(), second.start());
        return DOSE_FROM_BEFORE.matcher(before).find() && TO_BETWEEN.matcher(between).matches();
    }

    private static void setDose(MedicationMention.Builder b, String dose) {
        b.dose = dose.trim();
        Matcher m = DOSE_PARTS.matcher(b.dose);
        if (m.find()) {
            b.doseValue = Double.parseDouble(m.group(1));
            b.doseUnit = m.group(2).toLowerCase();
        }
    }

    /** A dose change with no explicit verb still says whether the dose went up or down. */
    private static void directionOfChange(MedicationMention.Builder b, String from, String to) {
        if (b.action != null && b.action != MedicationAction.MENTION && b.action != MedicationAction.CONTINUE) return;
        Matcher f = DOSE_PARTS.matcher(from), t = DOSE_PARTS.matcher(to);
        if (!f.find() || !t.find() || !f.group(2).equalsIgnoreCase(t.group(2))) return;
        int cmp = Double.compare(Double.parseDouble(t.group(1)), Double.parseDouble(f.group(1)));
        if (cmp != 0) b.action = cmp > 0 ? MedicationAction.INCREASE : MedicationAction.DECREASE;
    }

    private static void attachCarriedOutcomes(String text, Span s, MedicationMention.Builder carry, Vocabulary vocab) {
        boolean used = false;
        // "...reduce her citalopram. She reduced the dose from 60 mg to 40 mg.": the dose of the drug just mentioned
        if (carry.dose == null && DOSE_REFERENCE.matcher(text.substring(s.start(), s.end())).find()) {
            List<Hit<String>> doses = DOSES.findAll(text, s.start(), s.end());
            Hit<String> pick = null;
            for (int k = 0; k < doses.size(); k++) {
                if (k + 1 < doses.size() && isChangeFrom(text, s, doses.get(k), doses.get(k + 1))) continue;
                pick = doses.get(k);
                if (k > 0 && isChangeFrom(text, s, doses.get(k - 1), pick)) directionOfChange(carry, doses.get(k - 1).text(), pick.text());
                break;
            }
            if (pick != null) {
                setDose(carry, pick.text());
                used = true;
            }
        }
        for (Hit<String> se : sideEffectHits(text, s, List.of(), vocab)) {
            if (NegationDetector.isNegated(text, s, se.span())) continue;
            carry.sideEffects.add(new SideEffectFinding(se.value(), se.text(), se.start(), se.end(), false));
            used = true;
        }
        for (Hit<ResponseCategory> r : vocab.responses().findAll(text, s.start(), s.end())) {
            if (isConditional(text, s, r.span())) continue;
            if (rank(r.value()) > rank(carry.response)) carry.response = r.value();
            used = true;
        }
        if (used) {
            carry.confidence = Math.min(carry.confidence, 0.6);
            carry.evidenceEnd = s.end();
            carry.evidence = text.substring(carry.evidenceStart, s.end());
            if (carry.action != null && carry.action.closesEpisode()) {
                carry.discontinuationReason = reasonFor(carry, false);
            }
        }
    }

    private static List<ConceptHit> dropBrandRepeats(List<ConceptHit> hits, String text) {
        List<ConceptHit> out = new ArrayList<>();
        for (ConceptHit h : hits) {
            if (!out.isEmpty()) {
                ConceptHit prev = out.get(out.size() - 1);
                if (prev.concept().id().equals(h.concept().id())
                        && BRAND_IN_PARENS.matcher(text.substring(prev.end(), h.start())).matches()) {
                    continue; // "olanzapine (Zyprexa)"
                }
            }
            out.add(h);
        }
        return out;
    }

    private static int rank(Certainty c) {
        if (c == null) return 0;
        return switch (c) {
            case CURRENT -> 0;
            case HISTORICAL -> 1;
            case HYPOTHETICAL -> 2;
            case NEGATED -> 3;
        };
    }

    private static int rank(ResponseCategory r) {
        if (r == null) return 0;
        return switch (r) {
            case GOOD -> 1;
            case PARTIAL -> 2;
            case NONE, WORSENING -> 3;
        };
    }

    // ------------------------------------------------------------------------------------

    /** Per-sentence state: mentions, coordinated groups, delimiters and distance costs. */
    private static final class SentenceContext {
        final String text;
        final Span sentence;
        final List<ConceptHit> hits;
        final List<MedicationMention.Builder> builders = new ArrayList<>();
        final List<List<Integer>> groups = new ArrayList<>();
        final List<Span> strong;
        final List<Span> weak;
        final List<Span> causal;

        SentenceContext(String text, Span sentence, List<ConceptHit> hits) {
            this.text = text;
            this.sentence = sentence;
            this.hits = hits;
            String evidence = text.substring(sentence.start(), sentence.end());
            for (ConceptHit h : hits) {
                MedicationMention.Builder b = MedicationMention.builder();
                b.conceptId = h.concept().id();
                b.conceptName = h.concept().name();
                b.drugClass = h.concept().drugClass();
                b.matchedText = h.text();
                b.start = h.start();
                b.end = h.end();
                b.evidence = evidence;
                b.evidenceStart = sentence.start();
                b.evidenceEnd = sentence.end();
                b.extractor = NAME;
                builders.add(b);
            }
            for (int i = 0; i < hits.size(); i++) {
                if (i > 0 && isListJoin(text.substring(hits.get(i - 1).end(), hits.get(i).start()))) {
                    groups.get(groups.size() - 1).add(i);
                } else {
                    List<Integer> g = new ArrayList<>();
                    g.add(i);
                    groups.add(g);
                }
            }
            strong = STRONG_DELIMITERS.findAll(text, sentence.start(), sentence.end()).stream().map(Hit::span).toList();
            weak = WEAK_DELIMITERS.findAll(text, sentence.start(), sentence.end()).stream().map(Hit::span).toList();
            causal = CAUSAL.findAll(text, sentence.start(), sentence.end()).stream().map(Hit::span).toList();
        }

        private static boolean isListJoin(String between) {
            String b = PARENS.matcher(between).replaceAll(" ");
            b = blank(b, DOSES);
            b = blank(b, FREQUENCIES);
            b = blank(b, ROUTES);
            return LIST_JOINER.matcher(b).matches();
        }

        private static String blank(String s, Lexicon<String> lex) {
            StringBuilder sb = new StringBuilder(s);
            for (Hit<String> h : lex.findAll(s)) {
                for (int i = h.start(); i < h.end(); i++) sb.setCharAt(i, ' ');
            }
            return sb.toString();
        }

        List<Integer> allIndexes() {
            List<Integer> all = new ArrayList<>();
            for (int i = 0; i < hits.size(); i++) all.add(i);
            return all;
        }

        Span groupSpan(List<Integer> g) {
            return new Span(hits.get(g.get(0)).start(), hits.get(g.get(g.size() - 1)).end());
        }

        int cost(Span cue, Span target) {
            if (cue.overlaps(target)) return 0;
            int from = cue.end() <= target.start() ? cue.end() : target.end();
            int to = cue.end() <= target.start() ? target.start() : cue.start();
            int c = to - from;
            for (Span d : strong) if (d.start() >= from && d.end() <= to) c += STRONG_PENALTY;
            for (Span d : weak) if (d.start() >= from && d.end() <= to) c += WEAK_PENALTY;
            return c;
        }

        List<Integer> nearestGroup(Span cue) {
            return groups.stream().min(Comparator.comparingInt(g -> cost(cue, groupSpan(g)))).orElse(List.of());
        }

        MedicationMention.Builder nearestMention(Span cue, List<Integer> candidates) {
            int best = -1;
            int bestCost = Integer.MAX_VALUE;
            for (int i : candidates) {
                int c = cost(cue, hits.get(i).span());
                if (c < bestCost) {
                    bestCost = c;
                    best = i;
                }
            }
            return best < 0 ? null : builders.get(best);
        }

        /** Dose/frequency target: nearest mention to the left within the window, else to the right. */
        MedicationMention.Builder attributeTarget(Span attr) {
            MedicationMention.Builder best = null;
            int bestDist = Integer.MAX_VALUE;
            for (int i = 0; i < hits.size(); i++) {
                ConceptHit h = hits.get(i);
                if (h.end() <= attr.start()) {
                    int d = cost(attr, h.span());
                    if (d <= DOSE_WINDOW && d < bestDist) {
                        bestDist = d;
                        best = builders.get(i);
                    }
                }
            }
            if (best != null) return best;
            for (int i = 0; i < hits.size(); i++) {
                ConceptHit h = hits.get(i);
                if (h.start() >= attr.end() && cost(attr, h.span()) <= DOSE_WINDOW) return builders.get(i);
            }
            return null;
        }

        private static final Pattern CONTRAST_BEFORE = Pattern.compile("(?i)\\b(?:rather than|instead of)\\s*$");

        /** Directional cues reach this far and never across a comma, semicolon or clause delimiter. */
        private static final int DIRECTIONAL_WINDOW = 60;

        private boolean clauseBreakBetween(int from, int to) {
            String between = text.substring(from, to);
            if (between.indexOf(',') >= 0 || between.indexOf(';') >= 0 || between.indexOf(':') >= 0) return true;
            for (Span d : strong) if (d.start() >= from && d.end() <= to) return true;
            return false;
        }

        /** Index of the first mention after the cue in the same clause, or -1. */
        int nextInClause(Span cue) {
            for (int i = 0; i < hits.size(); i++) {
                ConceptHit h = hits.get(i);
                if (h.start() < cue.end()) continue;
                if (h.start() - cue.end() > DIRECTIONAL_WINDOW || clauseBreakBetween(cue.end(), h.start())) return -1;
                return i;
            }
            return -1;
        }

        /** Index of the last mention before the cue in the same clause, or -1. */
        int previousInClause(Span cue) {
            for (int i = hits.size() - 1; i >= 0; i--) {
                ConceptHit h = hits.get(i);
                if (h.end() > cue.start()) continue;
                if (cue.start() - h.end() > DIRECTIONAL_WINDOW || clauseBreakBetween(h.end(), cue.start())) return -1;
                // "sulpiride rather than olanzapine would be preferable": skip the alternative being set aside
                if (CONTRAST_BEFORE.matcher(text.substring(Math.max(sentence.start(), h.start() - 20), h.start())).find()) {
                    continue;
                }
                return i;
            }
            return -1;
        }

        /** Raise the certainty of mention i and the list it belongs to ("asked about clozapine or sulpiride"). */
        void raiseGroup(int i, Certainty c) {
            if (i < 0) return;
            for (List<Integer> g : groups) {
                if (!g.contains(i)) continue;
                for (int j : g) {
                    MedicationMention.Builder b = builders.get(j);
                    if (rank(c) > rank(b.certainty)) b.certainty = c;
                }
            }
        }

        Span segmentOf(Span cue) {
            int segStart = sentence.start();
            int segEnd = sentence.end();
            for (Span d : strong) {
                if (d.end() <= cue.start()) segStart = Math.max(segStart, d.end());
                if (d.start() >= cue.end()) segEnd = Math.min(segEnd, d.start());
            }
            return new Span(segStart, segEnd);
        }

        List<Integer> indexesIn(Span seg) {
            List<Integer> out = new ArrayList<>();
            for (int i = 0; i < hits.size(); i++) {
                if (hits.get(i).start() >= seg.start() && hits.get(i).end() <= seg.end()) out.add(i);
            }
            return out;
        }

        /**
         * Target for a response or side-effect cue. A causal phrase before the cue
         * ("due to weight gain") links it to a medication being stopped/switched from, and
         * means it is an indication rather than an outcome for a medication being started.
         */
        MedicationMention.Builder outcomeTarget(Span cue) {
            Span seg = segmentOf(cue);
            boolean causalBefore = causal.stream()
                    .anyMatch(c -> c.start() >= seg.start() && c.end() <= cue.start());
            List<Integer> inSeg = indexesIn(seg);
            if (causalBefore) {
                List<Integer> closing = inSeg.stream()
                        .filter(i -> builders.get(i).action != null && builders.get(i).action.closesEpisode())
                        .toList();
                if (!closing.isEmpty()) return nearestMention(cue, closing);
                MedicationMention.Builder nearest = nearestMention(cue, allIndexes());
                if (nearest != null && nearest.action != null && nearest.action.opensEpisode()) {
                    List<Integer> others = allIndexes().stream()
                            .filter(i -> builders.get(i).action == null || !builders.get(i).action.opensEpisode())
                            .toList();
                    return others.isEmpty() ? null : nearestMention(cue, others);
                }
                return nearest;
            }
            return nearestMention(cue, allIndexes());
        }
    }
}
