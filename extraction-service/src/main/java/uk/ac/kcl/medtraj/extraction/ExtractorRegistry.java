package uk.ac.kcl.medtraj.extraction;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import uk.ac.kcl.medtraj.common.pipeline.ExtractionChoice;
import uk.ac.kcl.medtraj.core.nlp.MedicationExtractor;
import uk.ac.kcl.medtraj.extraction.llm.LlmClient;
import uk.ac.kcl.medtraj.extraction.medspacy.MedSpacyClient;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The extractor for each project's extraction type. A project that sets nothing uses the deployment's default
 * (EXTRACTION_MODE, EXTRACTION_HYBRID_BASE); the model (LLM_*) is the deployment's for every project.
 */
@Slf4j
@Component
public class ExtractorRegistry {

    private final ExtractionProperties props;
    private final LlmClient llm;
    private final MedSpacyClient medSpacy;
    private final MedicationExtractor defaultExtractor;
    private final Map<String, MedicationExtractor> cache = new ConcurrentHashMap<>();

    public ExtractorRegistry(ExtractionProperties props, LlmClient llm, MedSpacyClient medSpacy,
                             MedicationExtractor defaultExtractor) {
        this.props = props;
        this.llm = llm;
        this.medSpacy = medSpacy;
        this.defaultExtractor = defaultExtractor;
    }

    public MedicationExtractor defaultExtractor() {
        return defaultExtractor;
    }

    public MedicationExtractor forChoice(ExtractionChoice choice) {
        if (choice == null || choice.usesDeploymentDefaults()) return defaultExtractor;
        ExtractionProperties.Mode mode = parse(ExtractionProperties.Mode.class, choice.mode(), props.getMode());
        ExtractionProperties.HybridBase base = parse(ExtractionProperties.HybridBase.class, choice.hybridBase(), props.getHybridBase());
        if (mode == props.getMode() && (mode != ExtractionProperties.Mode.HYBRID || base == props.getHybridBase())) {
            return defaultExtractor;
        }
        return cache.computeIfAbsent(mode + "|" + base, k -> {
            ExtractionProperties p = new ExtractionProperties();
            p.setMode(mode);
            p.setHybridBase(base);
            p.setLlm(props.getLlm());
            p.setMedspacy(props.getMedspacy());
            MedicationExtractor x = ExtractorConfig.build(p, llm, medSpacy);
            log.info("Project extraction type {} -> {}", k, x.name());
            return x;
        });
    }

    private static <E extends Enum<E>> E parse(Class<E> type, String value, E fallback) {
        if (value == null || value.isBlank()) return fallback;
        try {
            return Enum.valueOf(type, value.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            log.warn("Unknown {} '{}'; using {}", type.getSimpleName(), value, fallback);
            return fallback;
        }
    }
}
