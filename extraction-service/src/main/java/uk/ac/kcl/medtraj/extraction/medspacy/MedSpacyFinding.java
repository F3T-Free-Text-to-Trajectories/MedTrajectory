package uk.ac.kcl.medtraj.extraction.medspacy;

/**
 * A side effect or treatment-response phrase found by medSpaCy, with its ConText modifiers. {@code kind} is
 * "side_effect" (value: canonical side-effect name) or "response" (value: GOOD | PARTIAL | NONE | WORSENING).
 * Offsets are UTF-16 indices into the note text.
 */
public record MedSpacyFinding(String kind, String value, int start, int end, String text, int sentenceStart,
                              int sentenceEnd, String section, boolean negated, boolean hypothetical,
                              boolean historical, boolean family, boolean uncertain) {

    public boolean isSideEffect() {
        return "side_effect".equals(kind);
    }
}
