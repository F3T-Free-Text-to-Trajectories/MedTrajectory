package uk.ac.kcl.medtraj.common.search;

import uk.ac.kcl.medtraj.core.model.StructuredMedication;

import java.time.Instant;
import java.time.LocalDate;

/** A structured medication record as stored in OpenSearch, normalised to the ontology where possible. */
public record MedicationDocument(String projectId,
                                 String recordId,
                                 String patientId,
                                 String rawDrug,
                                 String conceptId,
                                 String conceptName,
                                 String drugClass,
                                 LocalDate date,
                                 String dose,
                                 String jobId,
                                 Instant uploadedAt) {

    public StructuredMedication toStructured() {
        return new StructuredMedication(recordId, patientId, rawDrug, conceptId, date, dose);
    }
}
