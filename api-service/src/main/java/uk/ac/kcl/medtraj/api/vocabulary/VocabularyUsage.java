package uk.ac.kcl.medtraj.api.vocabulary;

/** Whether a side effect has been used: by a note's mentions, or by a dictionary release. */
public interface VocabularyUsage {

    /** Mentions, in any project, that record a side effect with this label. */
    long mentions(String label);

    /** Whether any dictionary release froze this concept. */
    boolean inRelease(String conceptId);
}
