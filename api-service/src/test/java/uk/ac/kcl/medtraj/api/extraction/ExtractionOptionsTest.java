package uk.ac.kcl.medtraj.api.extraction;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import uk.ac.kcl.medtraj.api.config.ApiProperties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExtractionOptionsTest {

    private static ExtractionOptions options() {
        ApiProperties p = new ApiProperties();
        p.getExtraction().setDefaultMode("hybrid");
        p.getExtraction().setModel("google/medgemma-27b-text-it");
        return new ExtractionOptions(p);
    }

    @Test
    void offersTheTypesAndTheDeploymentDefaults() {
        ExtractionOptions.OptionsDto o = options().options();
        assertThat(o.modes()).containsExactly("RULES", "LLM", "HYBRID", "MEDSPACY");
        assertThat(o.defaultMode()).isEqualTo("HYBRID");
        assertThat(o.defaultHybridBase()).isEqualTo("RULES");
        assertThat(o.model()).isEqualTo("google/medgemma-27b-text-it");
    }

    @Test
    void validatesAndNormalises() {
        ExtractionOptions o = options();
        assertThat(o.validate("hybrid", " medspacy ")).containsExactly("HYBRID", "MEDSPACY");
        assertThat(o.validate("", " ")).containsExactly(null, null);
        assertThatThrownBy(() -> o.validate("FAST", null)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> o.validate(null, "LLM")).isInstanceOf(ResponseStatusException.class);
    }
}
