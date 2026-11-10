package uk.ac.kcl.medtraj.common.pipeline;

import uk.ac.kcl.medtraj.core.model.OntologyConcept;

import java.util.List;

/** The medication concepts in scope for a project, served to workers by the API's internal endpoint. */
public record ScopeSnapshot(String projectId, int scopeVersion, List<OntologyConcept> concepts) {
}
