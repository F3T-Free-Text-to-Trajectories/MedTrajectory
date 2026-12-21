package uk.ac.kcl.medtraj.api.fhir;

import org.hl7.fhir.r4.model.AdverseEvent;
import org.hl7.fhir.r4.model.Bundle;
import org.hl7.fhir.r4.model.Coding;
import org.hl7.fhir.r4.model.MedicationStatement;
import org.hl7.fhir.r4.model.Observation;
import org.hl7.fhir.r4.model.Provenance;
import org.hl7.fhir.r4.model.Resource;
import org.junit.jupiter.api.Test;
import uk.ac.kcl.medtraj.api.dictionary.MappedCsvTest;
import uk.ac.kcl.medtraj.api.dictionary.ReleaseSnapshot;
import uk.ac.kcl.medtraj.core.analytics.AnalyticsConfig;
import uk.ac.kcl.medtraj.core.analytics.MedicationObservation;
import uk.ac.kcl.medtraj.core.analytics.MedicationObservation.Source;
import uk.ac.kcl.medtraj.core.analytics.PatientTrajectory;
import uk.ac.kcl.medtraj.core.analytics.TrajectoryBuilder;
import uk.ac.kcl.medtraj.core.model.Certainty;
import uk.ac.kcl.medtraj.core.model.ConceptIds;
import uk.ac.kcl.medtraj.core.model.DiscontinuationReason;
import uk.ac.kcl.medtraj.core.model.MedicationAction;
import uk.ac.kcl.medtraj.core.model.ResponseCategory;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Phase 6: a synthetic patient's trajectory as FHIR R4. Olanzapine is stopped for sedation, which resolves after the
 * stop; a later note also records relapse, a new effect and discontinuation symptoms. Aripiprazole is ongoing.
 */
class FhirExportBuilderTest {

    static final String SENTINEL = "SENTINEL-NOTE-TEXT";
    static final String BASE = "https://example.org/medtrajectory";

    static MedicationObservation note(String drug, String date, MedicationAction action, Certainty c, ResponseCategory r,
                                      DiscontinuationReason reason, List<String> sideEffects, String doc, List<String> afterStop) {
        return new MedicationObservation("SYN-9", drug, cap(drug), "ANTIPSYCHOTIC", LocalDate.parse(date), Source.NOTE, action,
                c, r, null, reason, sideEffects, "10 mg", 10.0, "mg", "1:" + doc, SENTINEL + " about " + drug, 0.9, 5, afterStop);
    }

    static List<MedicationObservation> monthly(String drug, String from, String to) {
        List<MedicationObservation> out = new ArrayList<>();
        for (LocalDate x = LocalDate.parse(from); !x.isAfter(LocalDate.parse(to)); x = x.plusMonths(1)) {
            out.add(new MedicationObservation("SYN-9", drug, cap(drug), "ANTIPSYCHOTIC", x, Source.STRUCTURED,
                    MedicationAction.MENTION, Certainty.CURRENT, null, null, null, List.of(), "10 mg", 10.0, "mg",
                    "1:rx-" + drug + "-" + x, SENTINEL + " raw drug", 1.0));
        }
        return out;
    }

    static String cap(String s) {
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    static List<MedicationObservation> observations() {
        List<MedicationObservation> o = new ArrayList<>(monthly("olanzapine", "2020-01-01", "2020-06-01"));
        o.add(note("olanzapine", "2020-03-02", MedicationAction.MENTION, Certainty.CURRENT, ResponseCategory.PARTIAL, null,
                List.of("Sedation"), "n1", List.of()));
        o.add(note("olanzapine", "2020-06-15", MedicationAction.STOP, Certainty.CURRENT, null, DiscontinuationReason.ADVERSE_EFFECT,
                List.of("Sedation"), "n2", List.of()));
        o.add(note("olanzapine", "2021-02-01", MedicationAction.STOP, Certainty.HISTORICAL, null, null, List.of(), "n3",
                List.of("SIDE_EFFECT_RESOLVED: Sedation", "RELAPSE", "NEW_EFFECT: Weight gain", "DISCONTINUATION_SYMPTOMS")));
        o.addAll(monthly("aripiprazole", "2021-03-01", "2021-08-01"));
        return o;
    }

    static List<Resource> build(ReleaseSnapshot snap) {
        List<MedicationObservation> obs = observations();
        PatientTrajectory t = new TrajectoryBuilder(AnalyticsConfig.defaults()).build("SYN-9", obs, LocalDate.parse("2021-09-01"));
        FhirExportBuilder b = new FhirExportBuilder(BASE, snap, 1L, Instant.parse("2026-12-15T12:00:00Z"));
        Map<String, FhirExportBuilder.NoteRef> notes = Map.of(
                "1:n1", new FhirExportBuilder.NoteRef("1:n1", "n1", LocalDate.parse("2020-03-02"), "Ward round"),
                "1:n2", new FhirExportBuilder.NoteRef("1:n2", "n2", LocalDate.parse("2020-06-15"), "Clinic letter"));
        List<Resource> rs = new ArrayList<>(b.header());
        rs.addAll(b.patient(t, obs, notes));
        return rs;
    }

    /** The test release with every concept the code defines, so every MedTrajectory code in the export is known. */
    static ReleaseSnapshot fullSnapshot() {
        ReleaseSnapshot s = MappedCsvTest.snapshotForOthers();
        List<ReleaseSnapshot.Concept> cs = new ArrayList<>();
        cs.add(new ReleaseSnapshot.Concept("olanzapine", "MEDICATION", "Olanzapine", null, null, "ACTIVE", null, "1.0.0"));
        cs.add(new ReleaseSnapshot.Concept("aripiprazole", "MEDICATION", "Aripiprazole", null, null, "ACTIVE", null, "1.0.0"));
        for (ConceptIds.Generated g : ConceptIds.generated()) {
            cs.add(new ReleaseSnapshot.Concept(g.id(), g.kind(), g.label(), null, g.valueSet(), "ACTIVE", null, "1.0.0"));
        }
        return new ReleaseSnapshot(s.version(), s.createdAt(), s.canonicalBase(), s.medtrajectoryVersion(), cs, s.systems(), s.mappings());
    }

    @Test
    void bundleIsValidR4AndHoldsNoNoteText() {
        ReleaseSnapshot snap = fullSnapshot();
        List<Resource> rs = build(snap);
        Bundle bundle = new FhirExportBuilder(BASE, snap, 1L, Instant.parse("2026-12-15T12:00:00Z")).bundle(rs);
        String json = FhirSupport.json(bundle, false);
        assertThat(json).doesNotContain(SENTINEL);
        assertThat(new R4Validator(FhirTerminology.build(snap)).errors(bundle)).isEmpty();
    }

    @Test
    void episodesAreMedicationStatementsWithTheirStopReason() {
        List<MedicationStatement> ms = of(build(null), MedicationStatement.class);
        assertThat(ms).hasSize(2);
        MedicationStatement olz = ms.get(0);
        assertThat(olz.getMedicationCodeableConcept().getCodingFirstRep().getCode()).isEqualTo("olanzapine");
        assertThat(olz.getStatus()).isEqualTo(MedicationStatement.MedicationStatementStatus.STOPPED);
        assertThat(olz.getStatusReasonFirstRep().getCodingFirstRep().getCode()).isEqualTo("stop_reason:adverse_effect");
        assertThat(olz.getEffectivePeriod().hasEnd()).isTrue();
        MedicationStatement ari = ms.get(1);
        assertThat(ari.getStatus()).isEqualTo(MedicationStatement.MedicationStatementStatus.ACTIVE);
        assertThat(ari.getEffectivePeriod().hasEnd()).isFalse();
    }

    @Test
    void sideEffectThatPersistedAfterTheStopIsANegativeDechallenge() {
        List<MedicationObservation> obs = new ArrayList<>(monthly("olanzapine", "2020-01-01", "2020-06-01"));
        obs.add(note("olanzapine", "2020-03-02", MedicationAction.MENTION, Certainty.CURRENT, null, null,
                List.of("Sedation"), "n1", List.of()));
        obs.add(note("olanzapine", "2020-06-15", MedicationAction.STOP, Certainty.CURRENT, null, null, List.of(), "n2", List.of()));
        obs.add(note("olanzapine", "2021-02-01", MedicationAction.STOP, Certainty.HISTORICAL, null, null, List.of("Sedation"), "n3",
                List.of("SIDE_EFFECT_PERSISTED: Sedation", "SIDE_EFFECT_PERSISTED: Tremor")));
        PatientTrajectory t = new TrajectoryBuilder(AnalyticsConfig.defaults()).build("SYN-9", obs, LocalDate.parse("2021-09-01"));
        List<Resource> rs = new FhirExportBuilder(BASE, null, 1L, Instant.parse("2026-12-15T12:00:00Z")).patient(t, obs, Map.of());
        Map<String, String> outcomes = new java.util.TreeMap<>();
        for (AdverseEvent a : of(rs, AdverseEvent.class)) {
            outcomes.put(a.getEvent().getCodingFirstRep().getCode(), a.getOutcome().getCodingFirstRep().getCode());
        }
        // sedation on the drug, still there after the stop; tremor named only as persisting
        assertThat(outcomes).containsEntry("sedation", "ongoing").containsEntry("tremor", "ongoing");
    }

    @Test
    void sideEffectThatResolvedAfterTheStopIsAPositiveDechallenge() {
        List<Resource> rs = build(MappedCsvTest.snapshotForOthers());
        AdverseEvent sedation = of(rs, AdverseEvent.class).stream()
                .filter(a -> "sedation".equals(a.getEvent().getCodingFirstRep().getCode())).findFirst().orElseThrow();
        assertThat(sedation.getOutcome().getCodingFirstRep().getCode()).isEqualTo("resolved");
        assertThat(sedation.getSuspectEntityFirstRep().getInstance().getReference()).isEqualTo("MedicationStatement/SYN-9-ms-1");
        // the project's release maps sedation exactly to an HPO code and to a licensed one: both are added as equivalent
        // codings (a licensed mapping stays in the deployment's own exports; it never enters an open release)
        assertThat(sedation.getEvent().getCoding()).extracting(Coding::getCode).containsExactly("sedation", "HP:9000003", "L1");
        Provenance p = of(rs, Provenance.class).stream()
                .filter(x -> x.getTargetFirstRep().getReference().equals("AdverseEvent/" + sedation.getIdElement().getIdPart()))
                .findFirst().orElseThrow();
        assertThat(p.getEntity()).extracting(e -> e.getWhat().getReference())
                .containsExactly("DocumentReference/note-n1", "DocumentReference/note-n2");
    }

    @Test
    void findingsAfterTheStopFollowTheAgreedMapping() {
        List<Resource> rs = build(null);
        List<Observation> obs = of(rs, Observation.class);
        assertThat(obs).extracting(o -> o.getValueCodeableConcept().getCodingFirstRep().getCode())
                .containsExactly("response:partial", "after_stop:relapse", "after_stop:new_effect");
        assertThat(obs).allSatisfy(o -> assertThat(o.getPartOfFirstRep().getReference()).isEqualTo("MedicationStatement/SYN-9-ms-1"));
        Observation newEffect = obs.get(2);
        assertThat(newEffect.getNoteFirstRep().getText()).isEqualTo("Effect: Weight gain");
        // a new effect is linked to the stopped course, but not attributed to the drug
        assertThat(of(rs, AdverseEvent.class)).noneMatch(a -> a.getEvent().getText().contains("Weight gain"));
        AdverseEvent withdrawal = of(rs, AdverseEvent.class).stream()
                .filter(a -> "after_stop:discontinuation_symptoms".equals(a.getEvent().getCodingFirstRep().getCode()))
                .findFirst().orElseThrow();
        assertThat(withdrawal.getSuspectEntityFirstRep().getInstance().getReference()).isEqualTo("MedicationStatement/SYN-9-ms-1");
    }

    static <T> List<T> of(List<Resource> rs, Class<T> type) {
        return rs.stream().filter(type::isInstance).map(type::cast).toList();
    }
}
