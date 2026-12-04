package uk.ac.kcl.medtraj.extraction.medspacy;

/**
 * One drug mention found by medSpaCy, with its ConText modifiers. Offsets are UTF-16 indices into the note text
 * (the client converts from Python's code-point offsets).
 */
public record MedSpacyHit(String conceptId, int start, int end, String text, int sentenceStart, int sentenceEnd,
                          String section, boolean negated, boolean hypothetical, boolean historical,
                          boolean family, boolean uncertain) {
}
