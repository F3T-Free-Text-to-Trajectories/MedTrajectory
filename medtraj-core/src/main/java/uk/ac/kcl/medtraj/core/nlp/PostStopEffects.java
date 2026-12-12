package uk.ac.kcl.medtraj.core.nlp;

import uk.ac.kcl.medtraj.core.model.AfterStopFinding;
import uk.ac.kcl.medtraj.core.model.AfterStopFinding.Kind;
import uk.ac.kcl.medtraj.core.model.DiscontinuationReason;
import uk.ac.kcl.medtraj.core.model.MedicationMention;
import uk.ac.kcl.medtraj.core.model.ResponseCategory;
import uk.ac.kcl.medtraj.core.model.SideEffectFinding;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What happens after a drug is stopped is recorded as such, not as its side effect or its response: "weight gain since
 * stopping olanzapine" (a new effect), "the tremor resolved after stopping haloperidol" (a side effect resolving),
 * "relapsed after coming off olanzapine", "much brighter since stopping sertraline", "dizzy and irritable since stopping
 * venlafaxine, likely discontinuation symptoms". When a mention follows such a cue ("since stopping", "after coming
 * off" ...), its sentence is read for these, whichever extractor found the mention:
 * <ul>
 *   <li>a side effect said to have gone is recorded as resolved, and left as the extractor found it;</li>
 *   <li>any other side effect in the sentence is taken off the drug and recorded as a withdrawal symptom (when the
 *       sentence speaks of withdrawal or discontinuation) or as a new effect, with a stop reason of adverse effect
 *       inferred from it;</li>
 *   <li>a worsening or relapse is recorded as a relapse, and an improvement as such, and either is taken off the drug's
 *       response (it is not how the drug worked while taken).</li>
 * </ul>
 * These findings are only recorded and shown with the course; they do not change how the course is classified.
 */
public final class PostStopEffects {

    private PostStopEffects() {
    }

    /** The cue right before the drug: "since stopping", "after coming off his", ... */
    private static final Pattern CUE = Pattern.compile(
            "(?i)\\b(?:since|after)\\s+(?:stopping|stopped|discontinuing|discontinued|ceasing|ceased|coming\\s+off|came\\s+off)"
            + "(?:\\s+(?:the|his|her|their|taking))?\\s*$");
    /** Wording that says an effect has gone or eased since the stop. */
    private static final Pattern RESOLVED = Pattern.compile(
            "(?i)\\b(?:resolv\\w*|settled|gone|subsid\\w*|eased|reduc\\w*|lessen\\w*|disappear\\w*|no longer|"
            + "lost (?:the |some )?weight)\\b");
    private static final Pattern WITHDRAWAL = Pattern.compile(
            "(?i)\\b(?:withdrawal|discontinuation (?:symptoms?|syndrome|effects?|reaction)|rebound|brain zaps?|flu-like)\\b");
    private static final Pattern RELAPSE = Pattern.compile(
            "(?i)\\b(?:relaps\\w*|deteriorat\\w*|decompensat\\w*|became (?:unwell|psychotic|manic|depressed)|"
            + "(?:readmitted|re-admitted)|(?:symptoms|voices|psychosis|paranoia) (?:have |has |had )?(?:returned|come back|re-?emerged))\\b");
    private static final Pattern IMPROVED = Pattern.compile(
            "(?i)\\b(?:improv\\w*|brighter|much better|feels better|feeling better|more alert|less sedated)\\b");

    public static List<MedicationMention> apply(List<MedicationMention> mentions, String text) {
        if (mentions.isEmpty() || text == null) return mentions;
        List<MedicationMention> out = new ArrayList<>(mentions.size());
        for (MedicationMention m : mentions) {
            boolean afterStop = m.start() > 0 && CUE.matcher(text.substring(Math.max(0, m.start() - 45), m.start())).find();
            if (!afterStop) {
                out.add(m);
                continue;
            }
            int s = Math.max(0, m.evidenceStart()), e = Math.min(text.length(), Math.max(m.evidenceEnd(), m.end()));
            if (e <= s) {
                s = text.lastIndexOf('.', Math.max(0, m.start() - 1)) + 1;
                int dot = text.indexOf('.', m.end());
                e = dot < 0 ? text.length() : dot + 1;
            }
            String sentence = text.substring(s, e);
            boolean resolved = RESOLVED.matcher(sentence).find(), withdrawal = WITHDRAWAL.matcher(sentence).find();
            MedicationMention.Builder b = m.toBuilder();
            List<AfterStopFinding> found = new ArrayList<>(m.afterStop());
            List<SideEffectFinding> kept = new ArrayList<>();
            for (SideEffectFinding f : m.sideEffects()) {
                boolean here = f.start() >= s && f.end() <= e;
                if (here && resolved) {
                    found.add(new AfterStopFinding(Kind.SIDE_EFFECT_RESOLVED, f.name(), f.text(), f.start(), f.end()));
                    kept.add(f);                                     // as the extractor found it
                } else if (here && !f.negated()) {
                    found.add(new AfterStopFinding(withdrawal ? Kind.DISCONTINUATION_SYMPTOMS : Kind.NEW_EFFECT,
                            f.name(), f.text(), f.start(), f.end()));
                } else {
                    kept.add(f);                                     // denied, or found in another sentence
                }
            }
            if (withdrawal && found.stream().noneMatch(f -> f.kind() == Kind.DISCONTINUATION_SYMPTOMS)) {
                Matcher w = WITHDRAWAL.matcher(sentence); w.find();
                found.add(new AfterStopFinding(Kind.DISCONTINUATION_SYMPTOMS, null, w.group(), s + w.start(), s + w.end()));
            }
            Matcher r = RELAPSE.matcher(sentence);
            boolean relapse = r.find();
            if (relapse || b.response == ResponseCategory.WORSENING) {
                found.add(new AfterStopFinding(Kind.RELAPSE, null, relapse ? r.group() : "worsening",
                        relapse ? s + r.start() : m.start(), relapse ? s + r.end() : m.end()));
                b.response = null;
            } else {
                // recorded only when the sentence says so, and not when it is an effect easing ("the sedation has
                // settled", withdrawal symptoms passing); either way a good response is not the stopped drug's
                Matcher i = IMPROVED.matcher(sentence);
                if (i.find() && !resolved && !withdrawal) {
                    found.add(new AfterStopFinding(Kind.IMPROVEMENT, null, i.group(), s + i.start(), s + i.end()));
                }
                if (b.response == ResponseCategory.GOOD || b.response == ResponseCategory.PARTIAL) b.response = null;
            }
            b.sideEffects = kept;
            if (b.discontinuationReason == DiscontinuationReason.ADVERSE_EFFECT && kept.stream().noneMatch(f -> !f.negated())) {
                b.discontinuationReason = null;
            }
            b.afterStop = found;
            out.add(b.build());
        }
        return out;
    }
}
