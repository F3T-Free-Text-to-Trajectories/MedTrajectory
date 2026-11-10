package uk.ac.kcl.medtraj.core.model;

/** Treatment response as documented in text. */
public enum ResponseCategory {
    GOOD, PARTIAL, NONE, WORSENING;

    public boolean isInadequate() {
        return this == NONE || this == WORSENING;
    }
}
