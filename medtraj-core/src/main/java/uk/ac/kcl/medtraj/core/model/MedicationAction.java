package uk.ac.kcl.medtraj.core.model;

/** What the text says happened to a medication. */
public enum MedicationAction {
    START, STOP, INCREASE, DECREASE, CONTINUE, SWITCH_FROM, SWITCH_TO, MENTION;

    public boolean opensEpisode() {
        return this == START || this == SWITCH_TO;
    }

    public boolean closesEpisode() {
        return this == STOP || this == SWITCH_FROM;
    }
}
