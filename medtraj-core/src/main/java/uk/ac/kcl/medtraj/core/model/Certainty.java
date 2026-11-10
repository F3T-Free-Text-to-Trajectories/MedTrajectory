package uk.ac.kcl.medtraj.core.model;

/** Whether a medication mention refers to a current, past, possible or negated exposure. */
public enum Certainty {
    CURRENT, HISTORICAL, HYPOTHETICAL, NEGATED;

    /** Only current mentions contribute to exposure episodes. */
    public boolean countsAsExposure() {
        return this == CURRENT;
    }
}
