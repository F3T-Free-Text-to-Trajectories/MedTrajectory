package uk.ac.kcl.medtraj.core.model;

import java.util.List;
import java.util.Objects;

/**
 * A medication concept from the project medication ontology.
 *
 * @param id        stable identifier (e.g. "olanzapine")
 * @param name      preferred display name
 * @param drugClass top-level therapeutic class (see {@link DrugClasses})
 * @param subClass  optional finer class (e.g. "Second generation", "SSRI")
 * @param atcCode   optional WHO ATC code
 * @param synonyms  brand names, abbreviations and alternative spellings used for text matching
 */
public record OntologyConcept(String id,
                              String name,
                              String drugClass,
                              String subClass,
                              String atcCode,
                              List<String> synonyms) {

    public OntologyConcept {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(name, "name");
        drugClass = drugClass == null ? DrugClasses.OTHER : drugClass;
        synonyms = synonyms == null ? List.of() : List.copyOf(synonyms);
    }

    public boolean isAntipsychotic() {
        return DrugClasses.ANTIPSYCHOTIC.equalsIgnoreCase(drugClass);
    }
}
