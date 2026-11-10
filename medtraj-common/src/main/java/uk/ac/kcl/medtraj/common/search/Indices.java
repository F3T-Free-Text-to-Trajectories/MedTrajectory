package uk.ac.kcl.medtraj.common.search;

import org.springframework.stereotype.Component;

/** Resolves index names from the configured prefix. */
@Component
public class Indices {

    private final String prefix;

    public Indices(OpenSearchProperties props) {
        this.prefix = props.indexPrefix();
    }

    /** Free-text clinical notes. */
    public String notes() {
        return prefix + "-notes";
    }

    /** Medication mentions extracted from notes. */
    public String mentions() {
        return prefix + "-mentions";
    }

    /** Structured medication records. */
    public String medications() {
        return prefix + "-medications";
    }

    public String[] all() {
        return new String[]{notes(), mentions(), medications()};
    }
}
