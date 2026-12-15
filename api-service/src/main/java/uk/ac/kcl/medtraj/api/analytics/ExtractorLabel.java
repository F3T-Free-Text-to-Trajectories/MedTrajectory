package uk.ac.kcl.medtraj.api.analytics;

import java.util.Locale;

/**
 * What an extractor label recorded on a note or mention says about how it was read: the extraction type, whether a
 * fallback read it (the configured extractor failed or could not be reached), and what failed. Labels:
 * <pre>
 *   "rules-v1 (medspacy-fallback)"                            medSpaCy failed
 *   "rules-v1 (llm-fallback)"                                 the LLM failed (LLM type, or hybrid with a rules base)
 *   "medspacy+rules-v1 (llm-fallback)"                        the LLM failed (hybrid, medSpaCy base)
 *   "hybrid(medspacy+rules-v1+llm:…) (medspacy-fallback)"     medSpaCy failed (hybrid)
 *   "medspacy+rules-v1 (medspacy-fallback) (llm-fallback)"    both failed (hybrid)
 * </pre>
 *
 * @param type     RULES, MEDSPACY, LLM or HYBRID
 * @param fallback whether a fallback read the note
 * @param failed   "medSpaCy", "the LLM" or "medSpaCy and the LLM", or null
 */
public record ExtractorLabel(String type, boolean fallback, String failed) {

    public static boolean isFallback(String label) {
        return label != null && label.toLowerCase(Locale.ROOT).contains("-fallback)");
    }

    /** @param configuredMode the project's extraction type, or null for the deployment's default (not known here) */
    public static ExtractorLabel of(String label, String configuredMode) {
        String e = label == null ? "" : label.toLowerCase(Locale.ROOT);
        boolean medspacyFailed = e.contains("(medspacy-fallback)");
        boolean llmFailed = e.contains("(llm-fallback)");
        boolean hybridName = e.startsWith("hybrid(");
        boolean medspacyBase = e.startsWith("medspacy+") || e.startsWith("hybrid(medspacy+");
        String mode = configuredMode == null ? "" : configuredMode.toUpperCase(Locale.ROOT);
        if (llmFailed) {
            // an LLM project falls back to the rules only, so a medSpaCy base means hybrid
            String type = medspacyBase || medspacyFailed || mode.equals("HYBRID") ? "HYBRID" : "LLM";
            return new ExtractorLabel(type, true, medspacyFailed ? "medSpaCy and the LLM" : "the LLM");
        }
        if (medspacyFailed) return new ExtractorLabel(hybridName ? "HYBRID" : "MEDSPACY", true, "medSpaCy");
        if (hybridName) return new ExtractorLabel("HYBRID", false, null);
        if (e.startsWith("llm:")) return new ExtractorLabel("LLM", false, null);
        if (e.startsWith("medspacy+")) return new ExtractorLabel("MEDSPACY", false, null);
        return new ExtractorLabel("RULES", false, null);
    }
}
