package uk.ac.kcl.medtraj.extraction.medspacy;

import uk.ac.kcl.medtraj.core.model.OntologyConcept;

import java.util.Collection;
import java.util.List;

/** Runs the medSpaCy pipeline for a project's medication scope over one note. */
public interface MedSpacyClient {

    List<MedSpacyHit> extract(String text, Collection<OntologyConcept> scope);

    /** Drug mentions plus side-effect and response findings; clients without findings support return null for them. */
    default MedSpacyResult analyse(String text, Collection<OntologyConcept> scope) {
        return new MedSpacyResult(extract(text, scope), null);
    }
}
