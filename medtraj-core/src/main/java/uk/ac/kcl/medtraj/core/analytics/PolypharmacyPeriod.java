package uk.ac.kcl.medtraj.core.analytics;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;

/** A period during which a patient was exposed to several medications concurrently. */
public record PolypharmacyPeriod(Type type,
                                 LocalDate start,
                                 LocalDate end,
                                 int maxConcurrent,
                                 List<String> conceptIds,
                                 List<String> conceptNames) {

    public enum Type {
        /** Two or more antipsychotics at once (beyond the cross-titration allowance). */
        ANTIPSYCHOTIC,
        /** At least the configured number of in-scope psychotropics at once. */
        PSYCHOTROPIC
    }

    public long durationDays() {
        return ChronoUnit.DAYS.between(start, end) + 1;
    }
}
