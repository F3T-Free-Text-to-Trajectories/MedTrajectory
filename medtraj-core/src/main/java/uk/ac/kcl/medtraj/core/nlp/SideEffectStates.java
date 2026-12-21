package uk.ac.kcl.medtraj.core.nlp;

import uk.ac.kcl.medtraj.core.model.MedicationMention;
import uk.ac.kcl.medtraj.core.model.ResponseCategory;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Response wording that describes a side effect is not the drug's response: in "the sedation has settled", "tremor
 * has not improved" or "sedation worse", the words after the side effect say how the side effect is, not how the
 * illness responded to the drug. A response phrase counts as describing a side effect when it follows one within three
 * words in the same clause. A mention whose sentence has response phrases only of that kind loses its response; one
 * with any other response phrase ("responded well to risperidone; the sedation has settled") keeps it. Whether the
 * side effect is still present is the extractor's own reading (negation cues), not changed here.
 */
public final class SideEffectStates {

    private SideEffectStates() {
    }

    /** Up to three words, and nothing that ends a clause, between the side effect and the response phrase. */
    private static final Pattern GAP = Pattern.compile("[ \\t]+(?:[\\p{L}'’-]+[ \\t]+){0,3}");

    public static List<MedicationMention> apply(List<MedicationMention> mentions, String text, Vocabulary vocab) {
        if (mentions.isEmpty() || text == null || vocab == null) return mentions;
        List<MedicationMention> out = new ArrayList<>(mentions.size());
        for (MedicationMention m : mentions) {
            int s = Math.max(0, m.evidenceStart()), e = Math.min(text.length(), m.evidenceEnd());
            if (m.response() == null || e <= s) {
                out.add(m);
                continue;
            }
            List<Hit<ResponseCategory>> responses = vocab.responses().findAll(text, s, e);
            List<Hit<String>> sideEffects = vocab.sideEffects().findAll(text, s, e);
            boolean any = !responses.isEmpty();
            boolean allDescribeSideEffects = any && responses.stream().allMatch(r -> describesSideEffect(text, r, sideEffects));
            if (allDescribeSideEffects) {
                MedicationMention.Builder b = m.toBuilder();
                b.response = null;
                out.add(b.build());
            } else {
                out.add(m);
            }
        }
        return out;
    }

    static boolean describesSideEffect(String text, Hit<ResponseCategory> r, List<Hit<String>> sideEffects) {
        for (Hit<String> se : sideEffects) {
            if (se.end() <= r.start() && GAP.matcher(text.substring(se.end(), r.start())).matches()) return true;
        }
        return false;
    }
}
