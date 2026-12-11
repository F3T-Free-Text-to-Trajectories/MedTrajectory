package uk.ac.kcl.medtraj.core.nlp;

import uk.ac.kcl.medtraj.core.model.Certainty;
import uk.ac.kcl.medtraj.core.model.MedicationMention;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Allergy and adverse-reaction sections ("Drug allergies: Haloperidol - EPSE", "Adverse drug reactions:" followed by
 * a list). Such an entry records a reaction to a drug the patient took before, and is carried forward into later
 * notes so that it is not prescribed again: it is neither current exposure nor a plan. Mentions in these sections are
 * labelled {@link Certainty#HISTORICAL} at the note's date, whatever the extractor said, keeping the reaction as a side
 * effect; negated mentions are left as they are. A section runs from its heading to the next blank line or the next
 * enumerated or headed line ("c) Physical health", "Plan:").
 */
public final class AllergySections {

    private AllergySections() {
    }

    /** A heading at the start of a line, optionally numbered ("b) Allergies and/or side effects", "Drug allergies:"). */
    private static final Pattern HEADING = Pattern.compile(
            "(?im)^[ \\t]*(?:[(]?[a-z0-9]{1,2}[.)][ \\t]*)?(?:known[ \\t]+)?(?:drug[ \\t]+|medication[ \\t]+)?"
            + "(?:allerg(?:y|ies)|adverse[ \\t]+(?:drug[ \\t]+)?reactions?|adrs?|(?:drug[ \\t]+)?intolerances?|sensitivities)"
            + "(?=[^a-z]|$)");
    /** The start of the next section: a blank line, an enumerated line, or a "Heading:" line. */
    private static final Pattern NEXT = Pattern.compile(
            "(?m)\\n[ \\t]*\\n|\\n[ \\t]*[(]?[a-z0-9]{1,2}[)][ \\t]|\\n[ \\t]*[A-Z][A-Za-z /&-]{1,40}:(?![^\\n]*(?:allerg|reaction|intoleran))");

    /** Character ranges [start, end) of the allergy and adverse-reaction sections of a note. */
    public static List<int[]> find(String text) {
        if (text == null || text.isEmpty()) return List.of();
        List<int[]> out = new ArrayList<>();
        Matcher h = HEADING.matcher(text);
        int from = 0;
        while (h.find(from)) {
            int start = h.start();
            Matcher n = NEXT.matcher(text);
            int end = n.find(h.end()) ? n.start() : text.length();
            out.add(new int[]{start, end});
            from = Math.max(end, h.end());
            if (from >= text.length()) break;
        }
        return out;
    }

    /** The mentions, with current or hypothetical ones inside an allergy section labelled historical. */
    public static List<MedicationMention> labelAllergies(List<MedicationMention> mentions, String text) {
        if (mentions.isEmpty()) return mentions;
        List<int[]> sections = find(text);
        if (sections.isEmpty()) return mentions;
        List<MedicationMention> out = new ArrayList<>(mentions.size());
        for (MedicationMention m : mentions) {
            boolean inSection = sections.stream().anyMatch(s -> s[0] <= m.start() && m.end() <= s[1]);
            if (inSection && (m.certainty() == Certainty.CURRENT || m.certainty() == Certainty.HYPOTHETICAL)) {
                MedicationMention.Builder b = m.toBuilder();
                b.certainty = Certainty.HISTORICAL;
                out.add(b.build());
            } else {
                out.add(m);
            }
        }
        return out;
    }
}
