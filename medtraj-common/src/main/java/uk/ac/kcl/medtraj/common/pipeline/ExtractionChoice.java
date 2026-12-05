package uk.ac.kcl.medtraj.common.pipeline;

/**
 * A project's extraction type. Each field may be null, meaning the deployment's default:
 * {@code mode} RULES | LLM | HYBRID | MEDSPACY; {@code hybridBase} RULES | MEDSPACY (what HYBRID combines the LLM with).
 * The model itself (LLM_*) is set for the whole deployment.
 */
public record ExtractionChoice(String mode, String hybridBase) {

    public static final ExtractionChoice DEFAULT = new ExtractionChoice(null, null);

    public boolean usesDeploymentDefaults() {
        return mode == null && hybridBase == null;
    }
}
