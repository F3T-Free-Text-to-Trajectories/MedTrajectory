package uk.ac.kcl.medtraj.core.analytics;

import org.junit.jupiter.api.Test;
import uk.ac.kcl.medtraj.core.TestOntology;
import uk.ac.kcl.medtraj.core.analytics.MedicationEpisode.EndReason;
import uk.ac.kcl.medtraj.core.analytics.MedicationObservation.Source;
import uk.ac.kcl.medtraj.core.model.Certainty;
import uk.ac.kcl.medtraj.core.model.DiscontinuationReason;
import uk.ac.kcl.medtraj.core.model.MedicationAction;
import uk.ac.kcl.medtraj.core.model.OntologyConcept;
import uk.ac.kcl.medtraj.core.model.ResponseCategory;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class TrajectoryBuilderTest {

    private final AnalyticsConfig cfg = AnalyticsConfig.defaults();
    private final TrajectoryBuilder builder = new TrajectoryBuilder(cfg);

    private static LocalDate d(String s) {
        return LocalDate.parse(s);
    }

    private static MedicationObservation obs(String drug, String date, MedicationAction action) {
        return obs(drug, date, action, null, null, List.of(), Certainty.CURRENT);
    }

    private static MedicationObservation obs(String drug, String date, MedicationAction action, ResponseCategory r,
                                             DiscontinuationReason reason, List<String> sideEffects, Certainty c) {
        OntologyConcept k = TestOntology.concept(drug);
        return new MedicationObservation("p1", k.id(), k.name(), k.drugClass(), d(date), Source.NOTE, action, c, r,
                null, reason, sideEffects, null, null, null, "doc", "evidence", 0.9);
    }

    /** Monthly structured records between two dates. */
    private static List<MedicationObservation> monthly(String drug, String from, String to) {
        List<MedicationObservation> out = new ArrayList<>();
        OntologyConcept k = TestOntology.concept(drug);
        for (LocalDate x = d(from); !x.isAfter(d(to)); x = x.plusMonths(1)) {
            out.add(new MedicationObservation("p1", k.id(), k.name(), k.drugClass(), x, Source.STRUCTURED,
                    MedicationAction.MENTION, Certainty.CURRENT, null, null, null, List.of(), "10mg", 10.0, "mg",
                    "rx", "rx", 1.0));
        }
        return out;
    }

    @Test
    void regularRecordsFormOneOngoingEpisode() {
        PatientTrajectory t = builder.build("p1", monthly("olanzapine", "2020-01-01", "2020-06-01"), d("2020-07-01"));
        assertEquals(1, t.episodes().size());
        MedicationEpisode e = t.episodes().get(0);
        assertEquals(d("2020-01-01"), e.start());
        assertEquals(d("2020-07-01"), e.end());
        assertEquals(EndReason.ONGOING, e.endReason());
        assertEquals(6, e.structuredObservations());
    }

    @Test
    void longGapSplitsEpisodesAndAppliesGracePeriod() {
        List<MedicationObservation> o = List.of(
                obs("risperidone", "2020-01-01", MedicationAction.MENTION),
                obs("risperidone", "2021-01-01", MedicationAction.MENTION));
        PatientTrajectory t = builder.build("p1", o, d("2021-01-01"));
        assertEquals(2, t.episodes().size());
        assertEquals(EndReason.LAPSED, t.episodes().get(0).endReason());
        assertEquals(d("2020-01-31"), t.episodes().get(0).end());
    }

    @Test
    void explicitStopClosesEpisodeWithReason() {
        List<MedicationObservation> o = List.of(
                obs("olanzapine", "2020-01-01", MedicationAction.START),
                obs("olanzapine", "2020-03-01", MedicationAction.MENTION, null, null, List.of("Weight gain"), Certainty.CURRENT),
                obs("olanzapine", "2020-04-01", MedicationAction.STOP, null, DiscontinuationReason.ADVERSE_EFFECT,
                        List.of(), Certainty.CURRENT));
        MedicationEpisode e = builder.build("p1", o, d("2021-01-01")).episodes().get(0);
        assertEquals(d("2020-04-01"), e.end());
        assertEquals(EndReason.STOPPED, e.endReason());
        assertEquals(DiscontinuationReason.ADVERSE_EFFECT, e.discontinuationReason());
        assertTrue(e.startExplicit());
        assertEquals(List.of("Weight gain"), e.sideEffects());
    }

    @Test
    void hypotheticalAndHistoricalMentionsDoNotCreateExposure() {
        List<MedicationObservation> o = List.of(
                obs("clozapine", "2020-01-01", MedicationAction.START, null, null, List.of(), Certainty.HYPOTHETICAL),
                obs("haloperidol", "2020-01-01", MedicationAction.MENTION, null, null, List.of(), Certainty.HISTORICAL));
        PatientTrajectory t = builder.build("p1", o, d("2020-02-01"));
        assertTrue(t.episodes().isEmpty());
        assertEquals(2, t.observations().size());
    }

    @Test
    void sustainedOverlapIsAntipsychoticPolypharmacy() {
        List<MedicationObservation> o = new ArrayList<>();
        o.addAll(monthly("olanzapine", "2020-01-01", "2020-12-01"));
        o.addAll(monthly("aripiprazole", "2020-06-01", "2021-06-01"));
        PatientTrajectory t = builder.build("p1", o, d("2021-06-01"));
        List<PolypharmacyPeriod> ap = t.polypharmacy().stream()
                .filter(p -> p.type() == PolypharmacyPeriod.Type.ANTIPSYCHOTIC).toList();
        assertEquals(1, ap.size());
        assertEquals(d("2020-06-01"), ap.get(0).start());
        assertEquals(List.of("aripiprazole", "olanzapine"), ap.get(0).conceptIds());
    }

    @Test
    void shortCrossTitrationIsNotPolypharmacy() {
        List<MedicationObservation> o = new ArrayList<>(monthly("olanzapine", "2020-01-01", "2020-05-01"));
        o.add(obs("olanzapine", "2020-05-15", MedicationAction.STOP));
        o.add(obs("aripiprazole", "2020-05-01", MedicationAction.START));
        o.addAll(monthly("aripiprazole", "2020-06-01", "2020-12-01"));
        PatientTrajectory t = builder.build("p1", o, d("2020-12-01"));
        assertTrue(t.polypharmacy().isEmpty(), "15 day overlap should be treated as cross-titration");
        assertEquals(TreatmentPattern.Type.SWITCH_UNSPECIFIED, t.patterns().get(0).type());
    }

    @Test
    void psychotropicPolypharmacyUsesThreshold() {
        List<MedicationObservation> o = new ArrayList<>();
        o.addAll(monthly("olanzapine", "2020-01-01", "2020-12-01"));
        o.addAll(monthly("sertraline", "2020-01-01", "2020-12-01"));
        o.addAll(monthly("lorazepam", "2020-03-01", "2020-08-01"));
        PatientTrajectory t = builder.build("p1", o, d("2020-12-01"));
        List<PolypharmacyPeriod> psy = t.polypharmacy().stream()
                .filter(p -> p.type() == PolypharmacyPeriod.Type.PSYCHOTROPIC).toList();
        assertEquals(1, psy.size());
        assertEquals(3, psy.get(0).maxConcurrent());
    }

    @Test
    void treatmentFailureSequenceLeadsToTrsAndClozapineDelay() {
        List<MedicationObservation> o = new ArrayList<>();
        // Risperidone: no response, stopped, switched to olanzapine.
        o.add(obs("risperidone", "2019-01-01", MedicationAction.START));
        o.add(obs("risperidone", "2019-03-01", MedicationAction.MENTION, ResponseCategory.NONE, null, List.of(), Certainty.CURRENT));
        o.add(obs("risperidone", "2019-04-01", MedicationAction.STOP, ResponseCategory.NONE, DiscontinuationReason.INEFFECTIVE, List.of(), Certainty.CURRENT));
        // Olanzapine: weight gain, stopped.
        o.add(obs("olanzapine", "2019-04-10", MedicationAction.START));
        o.add(obs("olanzapine", "2019-08-01", MedicationAction.STOP, null, DiscontinuationReason.ADVERSE_EFFECT, List.of("Weight gain"), Certainty.CURRENT));
        // Aripiprazole: no response.
        o.add(obs("aripiprazole", "2019-08-05", MedicationAction.START));
        o.add(obs("aripiprazole", "2019-11-01", MedicationAction.STOP, ResponseCategory.NONE, DiscontinuationReason.INEFFECTIVE, List.of(), Certainty.CURRENT));
        // Haloperidol bridging, then clozapine.
        o.add(obs("haloperidol", "2019-11-02", MedicationAction.START));
        o.add(obs("haloperidol", "2020-05-01", MedicationAction.STOP));
        o.add(obs("clozapine", "2020-05-01", MedicationAction.START));
        o.add(obs("clozapine", "2020-08-01", MedicationAction.MENTION, ResponseCategory.GOOD, null, List.of(), Certainty.CURRENT));

        PatientTrajectory t = builder.build("p1", o, d("2020-09-01"));
        List<TreatmentPattern.Type> types = t.patterns().stream().map(TreatmentPattern::type).toList();
        assertTrue(types.contains(TreatmentPattern.Type.FAILURE_INEFFECTIVE));
        assertTrue(types.contains(TreatmentPattern.Type.FAILURE_INTOLERANCE));
        assertTrue(types.contains(TreatmentPattern.Type.TRS_CRITERIA_MET));
        assertTrue(types.contains(TreatmentPattern.Type.CLOZAPINE_STARTED));

        TreatmentPattern first = t.patterns().get(0);
        assertEquals("risperidone", first.fromConceptId());
        assertEquals("olanzapine", first.toConceptId());

        PatientTrajectory.Metrics m = t.metrics();
        assertEquals(5, m.antipsychoticTrials());
        assertEquals("risperidone", m.firstAntipsychotic());
        assertEquals(d("2019-11-01"), m.trsCriteriaDate()); // last documented inadequate response
        assertEquals(d("2020-05-01"), m.clozapineStartDate());
        assertEquals(4, m.trialsBeforeClozapine());
        assertEquals(182L, m.clozapineDelayDays());
    }

    @Test
    void cohortSummarySuppressesSmallNumbers() {
        List<PatientTrajectory> ts = new ArrayList<>();
        for (int i = 0; i < 13; i++) {
            List<MedicationObservation> o = new ArrayList<>();
            OntologyConcept k = TestOntology.concept(i < 3 ? "clozapine" : "olanzapine");
            o.add(new MedicationObservation("p" + i, k.id(), k.name(), k.drugClass(), d("2020-01-01"), Source.STRUCTURED,
                    MedicationAction.MENTION, Certainty.CURRENT, null, null, null, List.of(), null, null, null, "r", "r", 1));
            ts.add(builder.build("p" + i, o, d("2020-02-01")));
        }
        CohortSummary s = new CohortAnalyzer(cfg).summarise(ts, TestOntology.CONCEPTS);
        assertEquals(13, s.patients().value());
        CohortSummary.DrugStat olz = s.drugs().stream().filter(x -> x.conceptId().equals("olanzapine")).findFirst().orElseThrow();
        CohortSummary.DrugStat cloz = s.drugs().stream().filter(x -> x.conceptId().equals("clozapine")).findFirst().orElseThrow();
        assertEquals(10, olz.patients().value());
        assertFalse(olz.patients().suppressed());
        // 3 < 10 is suppressed under the default threshold
        assertTrue(cloz.patients().suppressed());
        assertNull(cloz.patients().value());
        assertEquals(0, s.treatmentResistance().meetingCriteria().value());
    }

    @Test
    void countSuppression() {
        assertTrue(CohortSummary.Count.of(3, 10).suppressed());
        assertFalse(CohortSummary.Count.of(0, 10).suppressed());
        assertEquals(10, CohortSummary.Count.of(10, 10).value());
        assertEquals(3, CohortSummary.Count.of(3, 0).value());
    }
}
