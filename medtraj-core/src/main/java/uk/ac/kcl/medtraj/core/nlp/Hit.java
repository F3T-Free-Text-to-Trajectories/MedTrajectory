package uk.ac.kcl.medtraj.core.nlp;

/** A lexicon match: the category value it maps to and where it was found. */
public record Hit<T>(T value, int start, int end, String text) {
    public Span span() {
        return new Span(start, end);
    }
}
