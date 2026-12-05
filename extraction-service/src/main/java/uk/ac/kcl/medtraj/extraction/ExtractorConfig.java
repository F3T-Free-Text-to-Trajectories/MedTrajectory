package uk.ac.kcl.medtraj.extraction;

import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import uk.ac.kcl.medtraj.core.nlp.MedicationExtractor;
import uk.ac.kcl.medtraj.core.nlp.RuleBasedMedicationExtractor;
import uk.ac.kcl.medtraj.extraction.llm.HybridMedicationExtractor;
import uk.ac.kcl.medtraj.extraction.llm.LlmClient;
import uk.ac.kcl.medtraj.extraction.llm.LlmMedicationExtractor;
import uk.ac.kcl.medtraj.extraction.medspacy.MedSpacyClient;
import uk.ac.kcl.medtraj.extraction.medspacy.MedSpacyMedicationExtractor;

/** Selects the extractor implementation from {@code medtraj.extraction.mode}. */
@Slf4j
@Configuration
public class ExtractorConfig {

    @Bean
    MedicationExtractor medicationExtractor(ExtractionProperties props, LlmClient llmClient,
                                            MedSpacyClient medSpacyClient) {
        MedicationExtractor extractor = build(props, llmClient, medSpacyClient);
        log.info("Medication extraction mode: {} ({})", props.getMode(), extractor.name());
        return extractor;
    }

    /** The extractor for a configuration; shared by the service and the evaluation runner. */
    public static MedicationExtractor build(ExtractionProperties props, LlmClient llmClient, MedSpacyClient medSpacyClient) {
        RuleBasedMedicationExtractor rules = new RuleBasedMedicationExtractor();
        return switch (props.getMode()) {
            case RULES -> rules;
            case LLM -> new LlmMedicationExtractor(llmClient, rules, props.getLlm().getMaxChars());
            case HYBRID -> new HybridMedicationExtractor(
                    props.getHybridBase() == ExtractionProperties.HybridBase.MEDSPACY
                            ? new MedSpacyMedicationExtractor(rules, medSpacyClient) : rules,
                    new LlmMedicationExtractor(llmClient, rules, props.getLlm().getMaxChars()));
            case MEDSPACY -> new MedSpacyMedicationExtractor(rules, medSpacyClient);
        };
    }
}
