package uk.ac.kcl.medtraj.api.dictionary;

import lombok.Getter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Feature flags and settings for the concept dictionary and FHIR (see docs/CONCEPT-DICTIONARY.md, section 8). */
@Getter
@Component
public class DictionaryProperties {

    /** Placeholder canonical base, to be replaced before the first public release. */
    public static final String PLACEHOLDER_BASE = "https://example.org/medtrajectory";

    /** Mapping tables, pack loading, review, mapped exports and releases. Off: only the read-only concept list. */
    private final boolean mappingsEnabled;

    /** FHIR R4 export of patient trajectories. */
    private final boolean fhirExportEnabled;

    /** Canonical base URL of MedTrajectory's FHIR CodeSystems, ValueSets and identifiers. Must stay stable. */
    private final String canonicalBase;

    public DictionaryProperties(@Value("${medtraj.dictionary.mappings.enabled:false}") boolean mappingsEnabled,
                                @Value("${medtraj.export.fhir.enabled:false}") boolean fhirExportEnabled,
                                @Value("${medtraj.fhir.canonical-base:" + PLACEHOLDER_BASE + "}") String canonicalBase) {
        this.mappingsEnabled = mappingsEnabled;
        this.fhirExportEnabled = fhirExportEnabled;
        String base = canonicalBase == null || canonicalBase.isBlank() ? PLACEHOLDER_BASE : canonicalBase.trim();
        this.canonicalBase = base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
    }

    public boolean placeholderBase() {
        return PLACEHOLDER_BASE.equals(canonicalBase);
    }
}
