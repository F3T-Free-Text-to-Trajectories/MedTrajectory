package uk.ac.kcl.medtraj.common.pipeline;

import uk.ac.kcl.medtraj.core.nlp.Vocabulary;

import java.util.List;

/**
 * The deployment's side-effect and response vocabulary as the API serves it to the extraction service
 * ({@code GET /internal/vocabulary}): the active terms of every active concept, in matching order.
 */
public record VocabularySnapshot(int version, List<Vocabulary.Term> sideEffects, List<Vocabulary.Term> responses) {

    public Vocabulary toVocabulary() {
        return Vocabulary.of(String.valueOf(version), sideEffects, responses);
    }
}
