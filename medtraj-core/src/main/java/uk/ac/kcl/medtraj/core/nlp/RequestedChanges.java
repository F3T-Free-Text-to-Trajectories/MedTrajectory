package uk.ac.kcl.medtraj.core.nlp;

import uk.ac.kcl.medtraj.core.model.Certainty;
import uk.ac.kcl.medtraj.core.model.MedicationAction;
import uk.ac.kcl.medtraj.core.model.MedicationMention;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * A patient asking to stop or reduce a drug ("requesting to stop lithium", "wants to come off her olanzapine") is still
 * taking it: the request is not a stop. Whichever extractor read the mention, it stays current and its action becomes a
 * mention (no stop or dose change on the note's date, and no stop reason). A request to try or start a drug is
 * hypothetical instead (a cue in the extractors).
 */
public final class RequestedChanges {

    private RequestedChanges() {
    }

    /** The request right before the drug. */
    private static final Pattern REQUEST_TO_STOP = Pattern.compile(
            "(?i)\\b(?:request(?:s|ed|ing)?|ask(?:s|ed|ing)?|wants?|wanted|wanting|wish(?:es|ed|ing)?|keen|would like|hoping|hopes?)"
            + "\\s+to\\s+(?:stop|come\\s+off|reduce|cut\\s+down(?:\\s+on)?|discontinue|cease|decrease|lower)"
            + "(?:\\s+(?:the|his|her|their|taking))?\\s*$");

    public static List<MedicationMention> apply(List<MedicationMention> mentions, String text) {
        if (mentions.isEmpty() || text == null) return mentions;
        List<MedicationMention> out = new ArrayList<>(mentions.size());
        for (MedicationMention m : mentions) {
            boolean requested = m.start() > 0
                    && REQUEST_TO_STOP.matcher(text.substring(Math.max(0, m.start() - 50), m.start())).find();
            if (!requested || m.certainty() == Certainty.NEGATED || m.certainty() == Certainty.HISTORICAL) {
                out.add(m);
                continue;
            }
            MedicationMention.Builder b = m.toBuilder();
            b.certainty = Certainty.CURRENT;
            if (b.action == MedicationAction.STOP || b.action == MedicationAction.DECREASE
                    || b.action == MedicationAction.SWITCH_FROM) {
                b.action = MedicationAction.MENTION;
            }
            b.discontinuationReason = null;
            out.add(b.build());
        }
        return out;
    }
}
