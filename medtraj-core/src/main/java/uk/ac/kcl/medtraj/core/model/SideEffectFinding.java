package uk.ac.kcl.medtraj.core.model;

/**
 * A side effect found near a medication mention.
 *
 * @param name     canonical side-effect name (e.g. "Weight gain")
 * @param text     the matched surface text
 * @param start    character offset in the document
 * @param end      character offset (exclusive)
 * @param negated  true when the text denies the side effect ("no tremor")
 */
public record SideEffectFinding(String name, String text, int start, int end, boolean negated) {
}
