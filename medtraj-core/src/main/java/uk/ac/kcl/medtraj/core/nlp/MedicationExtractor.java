package uk.ac.kcl.medtraj.core.nlp;

import uk.ac.kcl.medtraj.core.model.ClinicalNote;
import uk.ac.kcl.medtraj.core.model.MedicationMention;

import java.util.List;

/**
 * Extracts in-scope medication mentions, and their associated attributes (dose, action,
 * treatment response, side effects, adherence), from a clinical note.
 * Implementations: {@link RuleBasedMedicationExtractor} (transparent baseline) and an
 * LLM-backed extractor in the extraction service.
 */
public interface MedicationExtractor {

    String name();

    /**
     * @param note  the de-identified note
     * @param scope matcher built from the project's in-scope ontology concepts only
     */
    List<MedicationMention> extract(ClinicalNote note, ConceptMatcher scope);

    /**
     * As {@link #extract(ClinicalNote, ConceptMatcher)}, matching side effects and responses with {@code vocab}
     * (the deployment's vocabulary) instead of the built-in one. Extractors that match no vocabulary ignore it.
     */
    default List<MedicationMention> extract(ClinicalNote note, ConceptMatcher scope, Vocabulary vocab) {
        return extract(note, scope);
    }
}
