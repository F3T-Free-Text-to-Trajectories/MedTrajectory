package uk.ac.kcl.medtraj.api.extraction;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ResponseStatusException;
import uk.ac.kcl.medtraj.api.config.ApiProperties;

import java.util.List;

/** The extraction types a project can choose, and the deployment's defaults. */
@Component
public class ExtractionOptions {

    public static final List<String> MODES = List.of("RULES", "LLM", "HYBRID", "MEDSPACY");
    public static final List<String> HYBRID_BASES = List.of("RULES", "MEDSPACY");

    /** {@code model} is the deployment's LLM (LLM_MODEL), used by every project with an LLM or hybrid type. */
    public record OptionsDto(List<String> modes, List<String> hybridBases, String defaultMode, String defaultHybridBase,
                             String model) {
    }

    private final ApiProperties.Extraction cfg;

    public ExtractionOptions(ApiProperties props) {
        this.cfg = props.getExtraction();
    }

    public OptionsDto options() {
        return new OptionsDto(MODES, HYBRID_BASES, upper(cfg.getDefaultMode(), "RULES"), upper(cfg.getDefaultHybridBase(), "RULES"),
                StringUtils.hasText(cfg.getModel()) ? cfg.getModel() : null);
    }

    /** Checks a project's choice; blank values mean "the deployment default". Returns {mode, hybridBase} normalised. */
    public String[] validate(String mode, String hybridBase) {
        String m = blankToNull(mode), b = blankToNull(hybridBase);
        if (m != null && !MODES.contains(m = m.toUpperCase())) bad("Unknown extraction mode: " + mode);
        if (b != null && !HYBRID_BASES.contains(b = b.toUpperCase())) bad("Unknown hybrid base: " + hybridBase);
        return new String[]{m, b};
    }

    private static void bad(String msg) {
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, msg);
    }

    private static String blankToNull(String s) {
        return StringUtils.hasText(s) ? s.trim() : null;
    }

    private static String upper(String s, String fallback) {
        return StringUtils.hasText(s) ? s.trim().toUpperCase() : fallback;
    }
}
