package uk.ac.kcl.medtraj.common.pipeline;

import uk.ac.kcl.medtraj.core.model.OntologyConcept;

import java.util.List;

/**
 * The medication concepts in scope for a project, and how its notes are to be extracted, served to workers by the
 * API's internal endpoint. {@code extraction} is null from an API that predates project-level extraction settings.
 */
public record ScopeSnapshot(String projectId, int scopeVersion, List<OntologyConcept> concepts, ExtractionChoice extraction) {
}
