package uk.ac.kcl.medtraj.api.vocabulary;

import lombok.RequiredArgsConstructor;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** Seeds the vocabulary before anything queues notes (the demo project, order 10) or syncs the dictionary (20). */
@Component
@Order(5)
@RequiredArgsConstructor
public class VocabularyInitializer implements ApplicationRunner {

    private final VocabularyService vocabulary;

    @Override
    public void run(ApplicationArguments args) {
        vocabulary.seed();
    }
}
