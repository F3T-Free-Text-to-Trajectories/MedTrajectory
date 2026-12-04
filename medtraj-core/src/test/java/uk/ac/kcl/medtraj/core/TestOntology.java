package uk.ac.kcl.medtraj.core;

import uk.ac.kcl.medtraj.core.model.DrugClasses;
import uk.ac.kcl.medtraj.core.model.OntologyConcept;
import uk.ac.kcl.medtraj.core.nlp.ConceptMatcher;

import java.util.List;

/** Small ontology fixture used across tests. */
public final class TestOntology {

    public static final List<OntologyConcept> CONCEPTS = List.of(
            new OntologyConcept("olanzapine", "Olanzapine", DrugClasses.ANTIPSYCHOTIC, "Second generation", "N05AH03",
                    List.of("Zyprexa", "ZypAdhera")),
            new OntologyConcept("risperidone", "Risperidone", DrugClasses.ANTIPSYCHOTIC, "Second generation", "N05AX08",
                    List.of("Risperdal", "Risperdal Consta")),
            new OntologyConcept("aripiprazole", "Aripiprazole", DrugClasses.ANTIPSYCHOTIC, "Second generation", "N05AX12",
                    List.of("Abilify", "Abilify Maintena")),
            new OntologyConcept("sulpiride", "Sulpiride", DrugClasses.ANTIPSYCHOTIC, "First generation", "N05AL01",
                    List.of("Dolmatil")),
            new OntologyConcept("haloperidol", "Haloperidol", DrugClasses.ANTIPSYCHOTIC, "First generation", "N05AD01",
                    List.of("Haldol", "haloperidol decanoate")),
            new OntologyConcept("clozapine", "Clozapine", DrugClasses.ANTIPSYCHOTIC, "Second generation", "N05AH02",
                    List.of("Clozaril", "Zaponex")),
            new OntologyConcept("sertraline", "Sertraline", DrugClasses.ANTIDEPRESSANT, "SSRI", "N06AB06",
                    List.of("Lustral")),
            new OntologyConcept("lorazepam", "Lorazepam", DrugClasses.ANXIOLYTIC_HYPNOTIC, "Benzodiazepine", "N05BA06",
                    List.of("Ativan")),
            new OntologyConcept("procyclidine", "Procyclidine", DrugClasses.ANTICHOLINERGIC, "Antimuscarinic", "N04AA04",
                    List.of("Kemadrin")));

    private TestOntology() {
    }

    public static ConceptMatcher matcher() {
        return new ConceptMatcher(CONCEPTS);
    }

    public static OntologyConcept concept(String id) {
        return CONCEPTS.stream().filter(c -> c.id().equals(id)).findFirst().orElseThrow();
    }
}
