package uk.ac.kcl.medtraj.core.model;

import java.util.List;

/** Well-known therapeutic classes used by the analytics. The ontology may define others. */
public final class DrugClasses {
    public static final String ANTIPSYCHOTIC = "ANTIPSYCHOTIC";
    public static final String ANTIDEPRESSANT = "ANTIDEPRESSANT";
    public static final String MOOD_STABILISER = "MOOD_STABILISER";
    public static final String ANXIOLYTIC_HYPNOTIC = "ANXIOLYTIC_HYPNOTIC";
    public static final String ANTICHOLINERGIC = "ANTICHOLINERGIC";
    public static final String OTHER = "OTHER";

    public static final List<String> ALL = List.of(
            ANTIPSYCHOTIC, ANTIDEPRESSANT, MOOD_STABILISER, ANXIOLYTIC_HYPNOTIC, ANTICHOLINERGIC, OTHER);

    private DrugClasses() {
    }
}
