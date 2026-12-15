package uk.ac.kcl.medtraj.api.dictionary;

import lombok.RequiredArgsConstructor;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** After the medication ontology is seeded: adds any missing dictionary concepts and the built-in code systems. */
@Component
@Order(20)
@RequiredArgsConstructor
public class DictionaryInitializer implements ApplicationRunner {

    private final DictionaryService dictionary;

    @Override
    public void run(ApplicationArguments args) {
        dictionary.syncConcepts();
        dictionary.ensureSystems();
    }
}
