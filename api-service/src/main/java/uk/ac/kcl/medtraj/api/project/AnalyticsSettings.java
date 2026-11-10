package uk.ac.kcl.medtraj.api.project;

import jakarta.persistence.Embeddable;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import uk.ac.kcl.medtraj.core.analytics.AnalyticsConfig;

import java.util.Set;

/** Project-specific analytic assumptions (see {@link AnalyticsConfig}). */
@Embeddable
@Getter
@Setter
@NoArgsConstructor
public class AnalyticsSettings {

    private int maxGapDays = 120;
    private int graceDays = 30;
    private int polypharmacyMinOverlapDays = 28;
    private int psychotropicThreshold = 3;
    private int switchWindowDays = 90;
    private int minTrialsForTrs = 2;
    private int suppressionThreshold = 10;

    public AnalyticsConfig toConfig() {
        return new AnalyticsConfig(maxGapDays, graceDays, polypharmacyMinOverlapDays, psychotropicThreshold,
                switchWindowDays, minTrialsForTrs, Set.of("clozapine"), suppressionThreshold);
    }
}
