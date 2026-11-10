package uk.ac.kcl.medtraj.api.project;

/**
 * Project-level roles.
 * <ul>
 *   <li>VIEWER – population-level (suppressed) cohort analytics only</li>
 *   <li>ANALYST – plus pseudonymised patient timelines, documents, uploads and exports</li>
 *   <li>OWNER – plus membership, medication scope and analytic settings</li>
 * </ul>
 */
public enum ProjectRole {
    VIEWER(1), ANALYST(2), OWNER(3);

    private final int rank;

    ProjectRole(int rank) {
        this.rank = rank;
    }

    public boolean includes(ProjectRole required) {
        return rank >= required.rank;
    }
}
