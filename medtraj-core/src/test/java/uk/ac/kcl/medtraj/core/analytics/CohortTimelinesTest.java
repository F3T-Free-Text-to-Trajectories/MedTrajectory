package uk.ac.kcl.medtraj.core.analytics;

import org.junit.jupiter.api.Test;
import uk.ac.kcl.medtraj.core.TestOntology;
import uk.ac.kcl.medtraj.core.analytics.MedicationObservation.Source;
import uk.ac.kcl.medtraj.core.model.Certainty;
import uk.ac.kcl.medtraj.core.model.MedicationAction;
import uk.ac.kcl.medtraj.core.model.OntologyConcept;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CohortTimelinesTest {

    private static LocalDate d(String s) {
        return LocalDate.parse(s);
    }

    private static List<MedicationObservation> monthly(String pid, String drug, String from, String to) {
        OntologyConcept k = TestOntology.concept(drug);
        List<MedicationObservation> out = new ArrayList<>();
        for (LocalDate x = d(from); !x.isAfter(d(to)); x = x.plusMonths(1)) {
            out.add(new MedicationObservation(pid, k.id(), k.name(), k.drugClass(), x, Source.STRUCTURED,
                    MedicationAction.MENTION, Certainty.CURRENT, null, null, null, List.of(), null, null, null,
                    "rx", "rx", 1.0));
        }
        return out;
    }

    /** n patients: risperidone for 6 months then olanzapine; every other patient then clozapine. */
    private static List<PatientTrajectory> cohort(int n, AnalyticsConfig cfg) {
        TrajectoryBuilder b = new TrajectoryBuilder(cfg);
        List<PatientTrajectory> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            String p = "p" + i;
            List<MedicationObservation> o = new ArrayList<>();
            o.addAll(monthly(p, "risperidone", "2020-01-01", "2020-06-01"));
            o.addAll(monthly(p, "olanzapine", "2020-07-01", "2020-12-01"));
            if (i % 2 == 0) o.addAll(monthly(p, "clozapine", "2021-01-01", "2021-06-01"));
            out.add(b.build(p, o, d("2021-06-01")));
        }
        return out;
    }

    @Test
    void calendarCountsPatientsOnEachDrugPerMonth() {
        AnalyticsConfig cfg = AnalyticsConfig.defaults().withSuppressionThreshold(0);
        CohortTimelines.Calendar c = new CohortTimelines(cfg, 7, 24, 4).calendar(cohort(10, cfg));
        assertEquals("2020-01", c.months().get(0));
        assertEquals("2021-06", c.months().get(c.months().size() - 1));
        assertEquals(10, c.followUp().get(0).value());
        CohortTimelines.Series ris = c.series().stream().filter(s -> s.conceptId().equals("risperidone")).findFirst().orElseThrow();
        assertEquals(10, ris.patients().get(0).value());   // Jan 2020
        assertEquals(100.0, ris.percent().get(0));
        assertEquals(0, ris.patients().get(9).value());    // Oct 2020, after the switch
        CohortTimelines.Series cloz = c.series().stream().filter(s -> s.conceptId().equals("clozapine")).findFirst().orElseThrow();
        assertEquals(5, cloz.patients().get(14).value());  // Mar 2021
        assertEquals(50.0, cloz.percent().get(14));
    }

    @Test
    void alignedViewUsesTimeSinceFirstAntipsychotic() {
        AnalyticsConfig cfg = AnalyticsConfig.defaults().withSuppressionThreshold(0);
        CohortTimelines.Aligned a = new CohortTimelines(cfg, 7, 24, 4).aligned(cohort(10, cfg));
        assertEquals(10, a.atRisk().get(0).value());
        assertEquals(0, a.atRisk().get(24).value());        // follow-up ends at 17 months
        CohortTimelines.Series olz = a.series().stream().filter(s -> s.conceptId().equals("olanzapine")).findFirst().orElseThrow();
        assertEquals(0.0, olz.percent().get(0));
        assertEquals(100.0, olz.percent().get(8));
    }

    @Test
    void sequencesBuildLinesOfTreatment() {
        AnalyticsConfig cfg = AnalyticsConfig.defaults().withSuppressionThreshold(0);
        CohortTimelines.Sequences s = new CohortTimelines(cfg, 7, 24, 4).sequences(cohort(10, cfg));
        assertEquals(10, s.patients().value());
        assertEquals(List.of("1:risperidone", "2:olanzapine", "3:clozapine"), s.nodes().stream().map(CohortTimelines.Node::id).toList());
        assertEquals(10, s.links().get(0).patients().value());
        assertEquals("2:olanzapine", s.links().get(1).source());
        assertEquals(5, s.links().get(1).patients().value());
        assertEquals(0, s.hiddenLinks());
    }

    @Test
    void suppressionHidesSmallCellsAndFoldsRareDrugsIntoOther() {
        AnalyticsConfig cfg = AnalyticsConfig.defaults().withSuppressionThreshold(6);
        CohortTimelines t = new CohortTimelines(cfg, 7, 24, 4);
        List<PatientTrajectory> ts = cohort(10, cfg);
        CohortTimelines.Sequences s = t.sequences(ts);
        // clozapine (5 patients) is below k=6: folded into Other, which is itself suppressed
        CohortTimelines.Node other = s.nodes().stream().filter(n -> n.id().equals("3:other")).findFirst().orElseThrow();
        assertTrue(other.patients().suppressed());
        assertEquals(1, s.hiddenLinks());
        CohortTimelines.Series cloz = t.calendar(ts).series().stream().filter(x -> x.conceptId().equals("clozapine")).findFirst().orElseThrow();
        assertTrue(cloz.patients().get(14).suppressed());
        assertNull(cloz.percent().get(14));
    }
}
