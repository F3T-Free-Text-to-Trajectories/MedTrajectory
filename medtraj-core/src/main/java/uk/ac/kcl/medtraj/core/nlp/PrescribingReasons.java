package uk.ac.kcl.medtraj.core.nlp;

import uk.ac.kcl.medtraj.core.model.MedicationAction;
import uk.ac.kcl.medtraj.core.model.MedicationMention;
import uk.ac.kcl.medtraj.core.model.SideEffectFinding;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * A side effect named as the reason a drug is given is not that drug's side effect: in "metformin started for
 * antipsychotic-induced weight gain" or "propranolol prescribed to treat akathisia" the weight gain and the akathisia
 * are what the drug treats. Such a side effect is taken off the drug when it follows the drug in the same clause,
 * introduced by "for", "to treat", "to manage", "to help with", "to reduce" and the like. Not for a stop, a switch away
 * or a dose reduction ("olanzapine stopped because of weight gain", "reduced for sedation"), where the side effect is
 * the drug's own. A side effect named with another drug ("procyclidine started for stiffness on haloperidol") is
 * already attached to that drug. The side effect is not attributed to any other drug: the note does not say which.
 */
public final class PrescribingReasons {

    private PrescribingReasons() {
    }

    /** Actions where "for X" gives the reason the drug is given. */
    private static final Set<MedicationAction> GIVEN = EnumSet.of(MedicationAction.START, MedicationAction.SWITCH_TO,
            MedicationAction.CONTINUE, MedicationAction.INCREASE, MedicationAction.MENTION);

    /** The words right before the side effect: "for", "to treat" ..., then optionally "antipsychotic-induced", "the". */
    private static final Pattern REASON = Pattern.compile(
            "(?i)\\b(?:for|to\\s+(?:treat|manage|help\\s+with|help|reduce|counter|counteract|control|tackle|address))"
            + "\\s+(?:[\\p{L}]+[- ](?:induced|related|associated)\\s+)?(?:(?:the|his|her|their|this|ongoing|persistent)\\s+)?$");
    private static final Pattern CLAUSE_BREAK = Pattern.compile("(?i)\\b(?:but|however|whereas|although)\\b|[;.]");

    public static List<MedicationMention> apply(List<MedicationMention> mentions, String text) {
        if (mentions.isEmpty() || text == null) return mentions;
        List<MedicationMention> out = new ArrayList<>(mentions.size());
        for (MedicationMention m : mentions) {
            if (!GIVEN.contains(m.action()) || m.sideEffects().isEmpty()) {
                out.add(m);
                continue;
            }
            List<SideEffectFinding> kept = new ArrayList<>();
            for (SideEffectFinding f : m.sideEffects()) {
                if (!f.negated() && isReasonFor(text, m, f)) continue;
                kept.add(f);
            }
            if (kept.size() == m.sideEffects().size()) {
                out.add(m);
            } else {
                MedicationMention.Builder b = m.toBuilder();
                b.sideEffects = kept;
                out.add(b.build());
            }
        }
        return out;
    }

    /** The side effect comes after the drug, in the same clause, right after a "for ..." / "to treat ..." phrase. */
    static boolean isReasonFor(String text, MedicationMention m, SideEffectFinding f) {
        if (f.start() < m.end() || f.start() > text.length()) return false;
        String between = text.substring(m.end(), f.start());
        if (CLAUSE_BREAK.matcher(between).find()) return false;
        return REASON.matcher(between).find();
    }
}
