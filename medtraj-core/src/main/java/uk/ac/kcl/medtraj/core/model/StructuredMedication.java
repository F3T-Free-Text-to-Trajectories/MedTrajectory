package uk.ac.kcl.medtraj.core.model;

import java.time.LocalDate;

/**
 * A structured medication record (e.g. a prescription) after normalisation to the ontology.
 *
 * @param conceptId null when the raw drug string could not be mapped to the ontology
 */
public record StructuredMedication(String recordId,
                                   String patientId,
                                   String rawDrug,
                                   String conceptId,
                                   LocalDate date,
                                   String dose) {
}
