package uk.ac.kcl.medtraj.core.model;

/**
 * Something recorded as happening after a drug was stopped ("tremor resolved since stopping haloperidol", "relapsed
 * after coming off olanzapine"). It is not a side effect of, or a response to, the drug while it was taken: it is kept
 * apart, and shown with the course it follows. {@code name} is a side-effect name where there is one.
 */
public record AfterStopFinding(Kind kind, String name, String text, int start, int end) {

    public enum Kind {
        /** a side effect that went away after the stop (a positive dechallenge) */
        SIDE_EFFECT_RESOLVED,
        /** a side effect that continued after the stop (a negative dechallenge) */
        SIDE_EFFECT_PERSISTED,
        /** the illness returned or worsened after the stop */
        RELAPSE,
        /** the patient got better after the stop */
        IMPROVEMENT,
        /** withdrawal or discontinuation symptoms */
        DISCONTINUATION_SYMPTOMS,
        /** an effect that began after the stop */
        NEW_EFFECT
    }

    /** "NEW_EFFECT: Weight gain", "RELAPSE". */
    public String label() {
        return name == null || name.isBlank() ? kind.name() : kind.name() + ": " + name;
    }
}
