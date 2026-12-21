package uk.ac.kcl.medtraj.api.fhir;

import org.hl7.fhir.r4.model.AdverseEvent;
import org.hl7.fhir.r4.model.Attachment;
import org.hl7.fhir.r4.model.Bundle;
import org.hl7.fhir.r4.model.CodeableConcept;
import org.hl7.fhir.r4.model.Coding;
import org.hl7.fhir.r4.model.DateTimeType;
import org.hl7.fhir.r4.model.Device;
import org.hl7.fhir.r4.model.DocumentReference;
import org.hl7.fhir.r4.model.Enumerations;
import org.hl7.fhir.r4.model.Identifier;
import org.hl7.fhir.r4.model.MedicationStatement;
import org.hl7.fhir.r4.model.Observation;
import org.hl7.fhir.r4.model.Patient;
import org.hl7.fhir.r4.model.Period;
import org.hl7.fhir.r4.model.Provenance;
import org.hl7.fhir.r4.model.Reference;
import org.hl7.fhir.r4.model.Resource;
import uk.ac.kcl.medtraj.api.dictionary.ReleaseSnapshot;
import uk.ac.kcl.medtraj.core.analytics.MedicationEpisode;
import uk.ac.kcl.medtraj.core.analytics.MedicationObservation;
import uk.ac.kcl.medtraj.core.analytics.PatientTrajectory;
import uk.ac.kcl.medtraj.core.analytics.TrajectoryBuilder;
import uk.ac.kcl.medtraj.core.model.AfterStopFinding;
import uk.ac.kcl.medtraj.core.model.ConceptIds;
import uk.ac.kcl.medtraj.core.model.DiscontinuationReason;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * One patient's trajectory as FHIR R4 resources (docs/CONCEPT-DICTIONARY.md, section 7.2). It reads only derived
 * data: episodes, their outcomes and which notes each finding came from. Note text is never read or written, and
 * neither is the matched text of a mention: a note appears only as a {@link DocumentReference} with its ID, date and
 * type.
 * <ul>
 *   <li>episode → {@code MedicationStatement} (ongoing: active; stopped or switched: stopped; lapsed: completed),
 *       with the stop reason in {@code statusReason};</li>
 *   <li>side effect while on the drug → {@code AdverseEvent} with the episode as suspect entity; a side effect that
 *       resolved after the stop has {@code outcome} = resolved (a positive dechallenge), one that persisted after it
 *       {@code outcome} = ongoing (a negative dechallenge), both from existing R4 elements;</li>
 *   <li>discontinuation symptoms → a new {@code AdverseEvent} with the stopped drug as suspect;</li>
 *   <li>treatment response → {@code Observation}; new effect, relapse and improvement after a stop →
 *       {@code Observation}; both {@code partOf} the episode's {@code MedicationStatement};</li>
 *   <li>every finding → a {@code Provenance} naming the notes (and prescribing records) it came from.</li>
 * </ul>
 * Codings use MedTrajectory's own CodeSystems; where the project's dictionary release has an exact mapping, the
 * mapped code is added as a second coding.
 */
public final class FhirExportBuilder {

    private final String base;
    private final ReleaseSnapshot snap;
    private final Map<String, String> sideEffectIds;
    private final Long projectId;
    private final Instant recorded;
    private final Map<String, Map<String, ReleaseSnapshot.Mapping>> exact = new HashMap<>();

    /** A note's ID in the source system, its date and type: everything the export says about a note. */
    public record NoteRef(String docId, String sourceId, LocalDate date, String noteType) {
    }

    public FhirExportBuilder(String canonicalBase, ReleaseSnapshot snap, Long projectId, Instant recorded) {
        this(canonicalBase, snap, projectId, recorded, builtInSideEffectIds());
    }

    /**
     * @param liveSideEffectIds side-effect ids by label from the deployment's vocabulary, used when no dictionary
     *                          release was chosen ({@code snap} null); with a release, its own concepts are used
     */
    public FhirExportBuilder(String canonicalBase, ReleaseSnapshot snap, Long projectId, Instant recorded,
                             Map<String, String> liveSideEffectIds) {
        this.base = canonicalBase;
        this.snap = snap;
        this.sideEffectIds = snap != null ? snap.sideEffectIdsByLabel() : liveSideEffectIds;
        this.projectId = projectId;
        this.recorded = recorded;
        if (snap != null) {
            for (ReleaseSnapshot.Mapping m : snap.mappings()) {
                if ("EXACT".equals(m.predicate())) {
                    exact.computeIfAbsent(m.conceptId(), k -> new LinkedHashMap<>()).putIfAbsent(m.systemId(), m);
                }
            }
        }
    }

    /** The device that derived every resource, and the export's manifest. Written once per export. */
    public List<Resource> header() {
        Device d = new Device();
        d.setId("medtrajectory");
        d.addDeviceName().setName("MedTrajectory").setType(Device.DeviceNameType.USERFRIENDLYNAME);
        d.addVersion().setValue(uk.ac.kcl.medtraj.api.dictionary.DictionaryService.medtrajectoryVersion());

        Provenance manifest = new Provenance();
        manifest.setId("export-manifest");
        manifest.addTarget(new Reference("Device/medtrajectory"));
        manifest.setRecorded(Date.from(recorded));
        manifest.addAgent().setWho(new Reference("Device/medtrajectory"));
        manifest.addEntity().setRole(Provenance.ProvenanceEntityRole.SOURCE).setWhat(new Reference()
                .setIdentifier(new Identifier().setSystem(base + "/export-manifest").setValue("project=" + projectId))
                .setDisplay("MedTrajectory project " + projectId));
        manifest.addEntity().setRole(Provenance.ProvenanceEntityRole.SOURCE).setWhat(new Reference()
                .setIdentifier(new Identifier().setSystem(base + "/export-manifest")
                        .setValue("dictionary=" + (snap == null ? "none" : snap.version())))
                .setDisplay(snap == null ? "No dictionary release chosen: MedTrajectory codes only"
                        : "Concept dictionary release " + snap.version()));
        if (snap != null) {
            for (ReleaseSnapshot.CodeSystemInfo s : snap.systems()) {
                if (snap.mappingsTo(s.id()).isEmpty()) continue;
                manifest.addEntity().setRole(Provenance.ProvenanceEntityRole.SOURCE).setWhat(new Reference()
                        .setIdentifier(new Identifier().setSystem(base + "/export-manifest")
                                .setValue(s.id() + "=" + (s.release() == null ? "unknown" : s.release())))
                        .setDisplay(s.name()));
            }
        }
        return List.of(d, manifest);
    }

    /** The resources for one patient, in a stable order. */
    public List<Resource> patient(PatientTrajectory t, List<MedicationObservation> observations, Map<String, NoteRef> notes) {
        String pid = t.patientId();
        String p = safe(pid);
        List<Resource> out = new ArrayList<>();
        Patient patient = new Patient();
        patient.setId(p);
        patient.addIdentifier().setSystem(base + "/patient-id").setValue(pid);
        out.add(patient);
        Reference subject = new Reference("Patient/" + p);

        // which episode each piece of evidence belongs to: the same rule the trajectory was built with
        Map<MedicationEpisode, List<MedicationObservation>> byEpisode = new LinkedHashMap<>();
        for (MedicationEpisode e : t.episodes()) byEpisode.put(e, new ArrayList<>());
        for (MedicationObservation o : observations) {
            TrajectoryBuilder.Use use = TrajectoryBuilder.useOf(t.episodes(), o);
            if (use.episode() != null) byEpisode.get(use.episode()).add(o);
        }

        Map<String, DocumentReference> docs = new LinkedHashMap<>();
        List<Resource> findings = new ArrayList<>();
        List<Provenance> provenance = new ArrayList<>();
        int n = 0;
        for (Map.Entry<MedicationEpisode, List<MedicationObservation>> en : byEpisode.entrySet()) {
            MedicationEpisode e = en.getKey();
            List<MedicationObservation> evidence = en.getValue();
            n++;
            String msId = p + "-ms-" + n;
            MedicationStatement ms = medicationStatement(msId, e, subject);
            findings.add(ms);
            provenance.add(provenance(ms, evidence, notes, docs, subject));
            Reference msRef = new Reference("MedicationStatement/" + msId);

            // dechallenge: a side effect that resolved (positive) or persisted (negative) after the stop
            Set<String> resolved = new LinkedHashSet<>();
            Set<String> persisted = new LinkedHashSet<>();
            List<String[]> after = new ArrayList<>();
            for (String label : e.afterStop()) {
                String[] kv = label.split(": ", 2);
                if (kv[0].equals(AfterStopFinding.Kind.SIDE_EFFECT_RESOLVED.name()) && kv.length == 2) resolved.add(kv[1]);
                else if (kv[0].equals(AfterStopFinding.Kind.SIDE_EFFECT_PERSISTED.name()) && kv.length == 2) persisted.add(kv[1]);
                else after.add(kv);
            }
            resolved.removeAll(persisted);                  // both reported: the later "still there" is kept

            int k = 0;
            for (String name : e.sideEffects()) {
                k++;
                List<MedicationObservation> ev = evidence.stream().filter(o -> o.sideEffects().contains(name)).toList();
                AdverseEvent ae = adverseEvent(msId + "-ae-" + k, sideEffectConcept(name), subject, msRef, first(ev));
                if (resolved.remove(name)) ae.setOutcome(outcome("resolved", "Resolved"));
                else if (persisted.remove(name)) ae.setOutcome(outcome("ongoing", "Ongoing"));
                findings.add(ae);
                provenance.add(provenance(ae, ev, notes, docs, subject));
            }
            // a side effect recorded only as resolving or persisting after the stop still had to happen on the drug
            for (String name : resolved) {
                k++;
                addDechallengeOnly(findings, provenance, msId + "-ae-" + k, name, AfterStopFinding.Kind.SIDE_EFFECT_RESOLVED,
                        "resolved", "Resolved", evidence, notes, docs, subject, msRef);
            }
            for (String name : persisted) {
                k++;
                addDechallengeOnly(findings, provenance, msId + "-ae-" + k, name, AfterStopFinding.Kind.SIDE_EFFECT_PERSISTED,
                        "ongoing", "Ongoing", evidence, notes, docs, subject, msRef);
            }

            int r = 0;
            for (MedicationEpisode.DatedResponse resp : e.responses()) {
                r++;
                List<MedicationObservation> ev = evidence.stream()
                        .filter(o -> o.response() == resp.response() && resp.date().equals(o.date())).toList();
                Observation obs = observation(msId + "-response-" + r, FhirTerminology.TREATMENT_RESPONSE,
                        "Treatment response", outcomeConcept(ConceptIds.outcome(ConceptIds.ValueSet.RESPONSE, resp.response()),
                                ConceptIds.label(resp.response())), subject, msRef, resp.date());
                findings.add(obs);
                provenance.add(provenance(obs, ev, notes, docs, subject));
            }

            int a = 0;
            for (String[] kv : after) {
                a++;
                AfterStopFinding.Kind kind = AfterStopFinding.Kind.valueOf(kv[0]);
                String label = kv.length == 2 ? kv[0] + ": " + kv[1] : kv[0];
                List<MedicationObservation> ev = evidence.stream().filter(o -> o.afterStop().contains(label)).toList();
                CodeableConcept value = outcomeConcept(ConceptIds.outcome(ConceptIds.ValueSet.AFTER_STOP, kind), ConceptIds.label(kind));
                if (kind == AfterStopFinding.Kind.DISCONTINUATION_SYMPTOMS) {
                    CodeableConcept event = kv.length == 2 ? sideEffectConcept(kv[1]) : value;
                    if (kv.length == 2) event.setText("Discontinuation symptoms: " + kv[1]);
                    AdverseEvent ae = adverseEvent(msId + "-after-" + a, event, subject, msRef, first(ev));
                    findings.add(ae);
                    provenance.add(provenance(ae, ev, notes, docs, subject));
                } else {
                    Observation obs = observation(msId + "-after-" + a, FhirTerminology.AFTER_STOP,
                            "Finding after the medication was stopped", value, subject, msRef, first(ev));
                    if (kv.length == 2) obs.addNote().setText("Effect: " + kv[1]);
                    findings.add(obs);
                    provenance.add(provenance(obs, ev, notes, docs, subject));
                }
            }
        }
        out.addAll(docs.values());
        out.addAll(findings);
        out.addAll(provenance);
        return out;
    }

    public Bundle bundle(List<Resource> resources) {
        Bundle b = new Bundle();
        b.setType(Bundle.BundleType.COLLECTION);
        b.setTimestamp(Date.from(recorded));
        b.setIdentifier(new Identifier().setSystem(base + "/export").setValue(UUID.nameUUIDFromBytes(
                (projectId + "/" + recorded).getBytes(StandardCharsets.UTF_8)).toString()));
        for (Resource r : resources) {
            b.addEntry().setFullUrl(base + "/fhir/" + r.fhirType() + "/" + r.getIdElement().getIdPart()).setResource(r);
        }
        return b;
    }

    // ------------------------------------------------------------------ resources

    private MedicationStatement medicationStatement(String id, MedicationEpisode e, Reference subject) {
        MedicationStatement ms = new MedicationStatement();
        ms.setId(id);
        ms.setStatus(switch (e.endReason()) {
            case ONGOING -> MedicationStatement.MedicationStatementStatus.ACTIVE;
            case STOPPED, SWITCHED -> MedicationStatement.MedicationStatementStatus.STOPPED;
            case LAPSED -> MedicationStatement.MedicationStatementStatus.COMPLETED;
        });
        DiscontinuationReason reason = e.discontinuationReason();
        if (reason != null && reason != DiscontinuationReason.UNKNOWN && e.endReason() != MedicationEpisode.EndReason.ONGOING) {
            ms.addStatusReason(outcomeConcept(ConceptIds.outcome(ConceptIds.ValueSet.STOP_REASON, reason), ConceptIds.label(reason)));
        }
        CodeableConcept med = new CodeableConcept().setText(e.conceptName());
        med.addCoding(new Coding(FhirTerminology.codeSystemUrl(base, "MEDICATION"), e.conceptId(), e.conceptName())
                .setVersion(version()));
        mapped(med, e.conceptId());
        ms.setMedication(med);
        ms.setSubject(subject);
        Period period = new Period().setStartElement(day(e.start()));
        if (e.endReason() != MedicationEpisode.EndReason.ONGOING) period.setEndElement(day(e.end()));
        ms.setEffective(period);
        for (String dose : new LinkedHashSet<>(e.doses())) ms.addDosage().setText(dose);
        return ms;
    }

    /** A side effect named only in a dechallenge ("the sedation has settled since stopping"): its AdverseEvent, with the outcome. */
    private void addDechallengeOnly(List<Resource> findings, List<Provenance> provenance, String id, String name,
                                    AfterStopFinding.Kind kind, String outcomeCode, String outcomeLabel,
                                    List<MedicationObservation> evidence, Map<String, NoteRef> notes,
                                    Map<String, DocumentReference> docs, Reference subject, Reference msRef) {
        String label = kind.name() + ": " + name;
        List<MedicationObservation> ev = evidence.stream().filter(o -> o.afterStop().contains(label)).toList();
        AdverseEvent ae = adverseEvent(id, sideEffectConcept(name), subject, msRef, null);
        ae.setOutcome(outcome(outcomeCode, outcomeLabel));
        findings.add(ae);
        provenance.add(provenance(ae, ev, notes, docs, subject));
    }

    private AdverseEvent adverseEvent(String id, CodeableConcept event, Reference subject, Reference suspect, LocalDate date) {
        AdverseEvent ae = new AdverseEvent();
        ae.setId(id);
        ae.setActuality(AdverseEvent.AdverseEventActuality.ACTUAL);
        ae.setEvent(event);
        ae.setSubject(subject);
        if (date != null) ae.setDateElement(day(date));
        ae.addSuspectEntity().setInstance(suspect);
        return ae;
    }

    private Observation observation(String id, String type, String typeDisplay, CodeableConcept value, Reference subject,
                                    Reference partOf, LocalDate date) {
        Observation o = new Observation();
        o.setId(id);
        o.setStatus(Observation.ObservationStatus.FINAL);
        o.setCode(new CodeableConcept(new Coding(FhirTerminology.observationTypesUrl(base), type, typeDisplay)
                .setVersion(version())).setText(typeDisplay));
        o.setSubject(subject);
        if (date != null) o.setEffective(day(date));
        o.setValue(value);
        o.addPartOf(partOf);
        return o;
    }

    private Provenance provenance(Resource target, List<MedicationObservation> evidence, Map<String, NoteRef> notes,
                                  Map<String, DocumentReference> docs, Reference subject) {
        Provenance pr = new Provenance();
        pr.setId(target.getIdElement().getIdPart() + "-prov");
        pr.addTarget(new Reference(target.fhirType() + "/" + target.getIdElement().getIdPart()));
        pr.setRecorded(Date.from(recorded));
        pr.addAgent().setWho(new Reference("Device/medtrajectory"));
        Set<String> seen = new LinkedHashSet<>();
        for (MedicationObservation o : evidence.stream()
                .sorted(Comparator.comparing(MedicationObservation::date).thenComparing(x -> String.valueOf(x.docId()))).toList()) {
            if (o.docId() == null || !seen.add(o.docId())) continue;
            if (o.source() == MedicationObservation.Source.NOTE) {
                DocumentReference d = docs.computeIfAbsent(o.docId(), k -> document(k, notes.get(k), o.date(), subject));
                pr.addEntity().setRole(Provenance.ProvenanceEntityRole.SOURCE)
                        .setWhat(new Reference("DocumentReference/" + d.getIdElement().getIdPart()));
            } else {
                pr.addEntity().setRole(Provenance.ProvenanceEntityRole.SOURCE).setWhat(new Reference()
                        .setIdentifier(new Identifier().setSystem(base + "/prescribing-record-id").setValue(sourceId(o.docId())))
                        .setDisplay("Prescribing record"));
            }
        }
        if (pr.getEntity().isEmpty()) {
            pr.addEntity().setRole(Provenance.ProvenanceEntityRole.DERIVATION).setWhat(new Reference()
                    .setDisplay("Derived by MedTrajectory from the patient's notes and prescribing records"));
        }
        return pr;
    }

    /** A note, by its ID, date and type only. Its text is never exported. */
    private DocumentReference document(String docId, NoteRef note, LocalDate fallbackDate, Reference subject) {
        String source = note != null && note.sourceId() != null ? note.sourceId() : sourceId(docId);
        DocumentReference d = new DocumentReference();
        d.setId("note-" + safe(source));
        d.setStatus(Enumerations.DocumentReferenceStatus.CURRENT);
        d.addIdentifier().setSystem(base + "/note-id").setValue(source);
        d.setSubject(subject);
        LocalDate date = note != null && note.date() != null ? note.date() : fallbackDate;
        if (date != null) d.setDate(Date.from(date.atStartOfDay(ZoneOffset.UTC).toInstant()));
        if (note != null && note.noteType() != null && !note.noteType().isBlank()) {
            d.setType(new CodeableConcept().setText(note.noteType()));
        }
        d.addContent().setAttachment(new Attachment().setTitle("Clinical note (text not exported)"));
        return d;
    }

    // ------------------------------------------------------------------ codings

    private static Map<String, String> builtInSideEffectIds() {
        Map<String, String> out = new java.util.TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (uk.ac.kcl.medtraj.core.nlp.Vocabulary.Term t : uk.ac.kcl.medtraj.core.nlp.Vocabulary.builtInSideEffects()) {
            out.putIfAbsent(t.value(), ConceptIds.sideEffect(t.value()));
        }
        return out;
    }

    private CodeableConcept sideEffectConcept(String name) {
        String id = name == null ? null : sideEffectIds.get(name);
        CodeableConcept cc = new CodeableConcept().setText(name);
        if (id != null) {
            cc.addCoding(new Coding(FhirTerminology.codeSystemUrl(base, "SIDE_EFFECT"), id, name).setVersion(version()));
            mapped(cc, id);
        }
        return cc;
    }

    private CodeableConcept outcomeConcept(String id, String label) {
        return new CodeableConcept(new Coding(FhirTerminology.codeSystemUrl(base, "OUTCOME"), id, label)
                .setVersion(version())).setText(label);
    }

    private static CodeableConcept outcome(String code, String display) {
        return new CodeableConcept(new Coding("http://terminology.hl7.org/CodeSystem/adverse-event-outcome", code, display));
    }

    /** Adds the exactly matching code of each mapped terminology in the project's release (an equivalent coding). */
    private void mapped(CodeableConcept cc, String conceptId) {
        if (snap == null) return;
        for (ReleaseSnapshot.Mapping m : exact.getOrDefault(conceptId, Map.of()).values()) {
            snap.system(m.systemId()).ifPresent(s -> {
                Coding c = new Coding(s.fhirSystem(), m.code(), m.codeLabel());
                if (s.release() != null && !"http://snomed.info/sct".equals(s.fhirSystem())) c.setVersion(s.release());
                cc.addCoding(c);
            });
        }
    }

    private String version() {
        return snap == null ? null : snap.version();
    }

    // ------------------------------------------------------------------ helpers

    private static LocalDate first(List<MedicationObservation> ev) {
        return ev.stream().map(MedicationObservation::date).min(Comparator.naturalOrder()).orElse(null);
    }

    private static DateTimeType day(LocalDate d) {
        return new DateTimeType(d.toString());
    }

    private String sourceId(String key) {
        String prefix = projectId + ":";
        return key != null && key.startsWith(prefix) ? key.substring(prefix.length()) : key;
    }

    /** A FHIR id: letters, digits, "-" and "." only, at most 64 characters. */
    static String safe(String s) {
        String t = s.replaceAll("[^A-Za-z0-9.\\-]", "-");
        if (t.length() <= 40) return t;
        return t.substring(0, 20) + "-" + UUID.nameUUIDFromBytes(s.getBytes(StandardCharsets.UTF_8)).toString()
                .replace("-", "").substring(0, 16).toLowerCase(Locale.ROOT);
    }
}
