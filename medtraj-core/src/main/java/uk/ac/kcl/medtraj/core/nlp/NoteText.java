package uk.ac.kcl.medtraj.core.nlp;

import uk.ac.kcl.medtraj.core.model.AfterStopFinding;
import uk.ac.kcl.medtraj.core.model.MedicationMention;
import uk.ac.kcl.medtraj.core.model.SideEffectFinding;

import java.util.ArrayList;
import java.util.List;

/**
 * Notes typed in a word processor write apostrophes as typographic quotes ("didn’t", "doesn’t"), which the negation
 * and other cues of the extractors do not match. Extraction reads a copy with plain apostrophes: one character for one,
 * so every position in the note is unchanged. The text shown from a mention (the drug as written, its evidence, its
 * side effects) is then taken from the note as written.
 */
public final class NoteText {

    private NoteText() {
    }

    /** The note with typographic apostrophes as plain ones, same length. */
    public static String forAnalysis(String text) {
        if (text == null) return null;
        return text.replace('’', '\'').replace('‘', '\'').replace('ʼ', '\'');
    }

    /** The mentions found in {@code analysed} with their text taken from {@code original} (the same note as written). */
    public static List<MedicationMention> restore(List<MedicationMention> mentions, String analysed, String original) {
        if (original == null || original.equals(analysed) || mentions.isEmpty()) return mentions;
        List<MedicationMention> out = new ArrayList<>(mentions.size());
        for (MedicationMention m : mentions) {
            MedicationMention.Builder b = m.toBuilder();
            b.matchedText = as(original, analysed, m.matchedText(), m.start(), m.end());
            if (m.evidence() != null) {
                int at = analysed.indexOf(m.evidence(), Math.max(0, m.evidenceStart() - 2));
                if (at >= 0) b.evidence = original.substring(at, at + m.evidence().length());
            }
            b.sideEffects = new ArrayList<>(m.sideEffects().stream().map(f -> new SideEffectFinding(f.name(),
                    as(original, analysed, f.text(), f.start(), f.end()), f.start(), f.end(), f.negated())).toList());
            b.afterStop = new ArrayList<>(m.afterStop().stream().map(f -> new AfterStopFinding(f.kind(), f.name(),
                    as(original, analysed, f.text(), f.start(), f.end()), f.start(), f.end())).toList());
            out.add(b.build());
        }
        return out;
    }

    /** The note's own text at [start, end) when the analysed copy had {@code shown} there, else {@code shown}. */
    private static String as(String original, String analysed, String shown, int start, int end) {
        if (shown == null || start < 0 || end > analysed.length() || start >= end) return shown;
        return analysed.substring(start, end).equals(shown) ? original.substring(start, end) : shown;
    }
}
