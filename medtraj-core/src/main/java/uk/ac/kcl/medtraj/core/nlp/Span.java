package uk.ac.kcl.medtraj.core.nlp;

/** Half-open character range [start, end) in a document. */
public record Span(int start, int end) {
    public int length() {
        return end - start;
    }

    public boolean overlaps(Span o) {
        return start < o.end && o.start < end;
    }

    public boolean contains(int pos) {
        return pos >= start && pos < end;
    }

    /** Characters separating two spans (0 when they overlap). */
    public int distanceTo(Span o) {
        if (overlaps(o)) return 0;
        return o.start >= end ? o.start - end : start - o.end;
    }
}
