package uk.ac.kcl.medtraj.api.fhir;

import org.hl7.fhir.r4.model.CodeSystem;
import org.hl7.fhir.r4.model.CodeType;
import org.hl7.fhir.r4.model.ConceptMap;
import org.hl7.fhir.r4.model.Enumerations;
import org.hl7.fhir.r4.model.MetadataResource;
import org.hl7.fhir.r4.model.ValueSet;
import uk.ac.kcl.medtraj.api.dictionary.ConceptMapping;
import uk.ac.kcl.medtraj.api.dictionary.ReleaseSnapshot;
import uk.ac.kcl.medtraj.core.model.ConceptIds;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * A dictionary release as FHIR R4 terminology resources (docs/CONCEPT-DICTIONARY.md, section 7.1): one CodeSystem
 * per concept kind, one ValueSet per outcome value set and one ConceptMap per mapped terminology. Built from the same
 * snapshot as the SSSOM files, so the two always agree.
 */
public final class FhirTerminology {

    /** Observation codes used by the FHIR export: not dictionary concepts, but published with them. */
    public static final String OBSERVATION_TYPES = "medtrajectory-observation-type";
    public static final String TREATMENT_RESPONSE = "treatment-response";
    public static final String AFTER_STOP = "after-stop";

    private FhirTerminology() {
    }

    public static String codeSystemId(String kind) {
        return "medtrajectory-" + kind.toLowerCase(Locale.ROOT).replace('_', '-');
    }

    public static String codeSystemUrl(String base, String kind) {
        return base + "/CodeSystem/" + codeSystemId(kind);
    }

    public static String observationTypesUrl(String base) {
        return base + "/CodeSystem/" + OBSERVATION_TYPES;
    }

    public static List<MetadataResource> build(ReleaseSnapshot snap) {
        List<MetadataResource> out = new ArrayList<>();
        Date date = Date.from(snap.createdAt());
        for (String kind : List.of("MEDICATION", "SIDE_EFFECT", "OUTCOME")) {
            out.add(codeSystem(snap, kind, date));
        }
        out.add(observationTypes(snap, date));
        for (ConceptIds.ValueSet set : ConceptIds.ValueSet.values()) out.add(valueSet(snap, set, date));
        for (ReleaseSnapshot.CodeSystemInfo s : snap.systems()) {
            if (!snap.mappingsTo(s.id()).isEmpty()) out.add(conceptMap(snap, s, date));
        }
        return out;
    }

    private static <T extends MetadataResource> T common(T r, ReleaseSnapshot snap, String type, String id, String name,
                                                        String title, Date date) {
        r.setId(id);
        r.setUrl(snap.canonicalBase() + "/" + type + "/" + id);
        r.setVersion(snap.version());
        r.setName(name);
        r.setTitle(title);
        r.setStatus(Enumerations.PublicationStatus.ACTIVE);
        r.setExperimental(false);
        r.setDate(date);
        r.setPublisher("The F3T project");
        return r;
    }

    static CodeSystem codeSystem(ReleaseSnapshot snap, String kind, Date date) {
        String title = switch (kind) {
            case "MEDICATION" -> "MedTrajectory medication concepts";
            case "SIDE_EFFECT" -> "MedTrajectory side-effect concepts";
            default -> "MedTrajectory outcome concepts";
        };
        CodeSystem cs = common(new CodeSystem(), snap, "CodeSystem", codeSystemId(kind),
                "MedTrajectory" + camel(kind), title, date);
        cs.setDescription(title + " (concept dictionary release " + snap.version() + ").");
        cs.setCopyright("Published by the F3T project under CC BY 4.0.");
        cs.setCaseSensitive(true);
        cs.setContent(CodeSystem.CodeSystemContentMode.COMPLETE);
        cs.addProperty().setCode("status").setUri("http://hl7.org/fhir/concept-properties#status")
                .setType(CodeSystem.PropertyType.CODE).setDescription("active or deprecated");
        cs.addProperty().setCode("replacedBy").setType(CodeSystem.PropertyType.CODE)
                .setDescription("the concept that replaces a deprecated one");
        for (ReleaseSnapshot.Concept c : snap.concepts()) {
            if (!c.kind().equals(kind)) continue;
            CodeSystem.ConceptDefinitionComponent cc = cs.addConcept().setCode(c.id()).setDisplay(c.label());
            if (c.definition() != null && !c.definition().isBlank()) cc.setDefinition(c.definition());
            cc.addProperty().setCode("status").setValue(new CodeType(c.status().toLowerCase(Locale.ROOT)));
            if (c.replacedBy() != null) cc.addProperty().setCode("replacedBy").setValue(new CodeType(c.replacedBy()));
        }
        cs.setCount(cs.getConcept().size());
        return cs;
    }

    static CodeSystem observationTypes(ReleaseSnapshot snap, Date date) {
        CodeSystem cs = common(new CodeSystem(), snap, "CodeSystem", OBSERVATION_TYPES,
                "MedTrajectoryObservationType", "MedTrajectory observation types", date);
        cs.setDescription("What a MedTrajectory Observation records.");
        cs.setCaseSensitive(true);
        cs.setContent(CodeSystem.CodeSystemContentMode.COMPLETE);
        cs.addConcept().setCode(TREATMENT_RESPONSE).setDisplay("Treatment response")
                .setDefinition("The response to a medication documented in the notes.");
        cs.addConcept().setCode(AFTER_STOP).setDisplay("Finding after a medication was stopped")
                .setDefinition("What notes recorded as happening after a course stopped (relapse, improvement, a new effect).");
        cs.setCount(2);
        return cs;
    }

    static ValueSet valueSet(ReleaseSnapshot snap, ConceptIds.ValueSet set, Date date) {
        String id = "medtrajectory-" + set.id().replace('_', '-');
        ValueSet vs = common(new ValueSet(), snap, "ValueSet", id, "MedTrajectory" + camel(set.id()), set.title(), date);
        vs.setDescription(set.title() + ", as MedTrajectory records it.");
        ValueSet.ConceptSetComponent inc = vs.getCompose().addInclude()
                .setSystem(codeSystemUrl(snap.canonicalBase(), "OUTCOME")).setVersion(snap.version());
        for (ReleaseSnapshot.Concept c : snap.concepts()) {
            if (set.id().equals(c.valueSet())) inc.addConcept().setCode(c.id()).setDisplay(c.label());
        }
        return vs;
    }

    static ConceptMap conceptMap(ReleaseSnapshot snap, ReleaseSnapshot.CodeSystemInfo s, Date date) {
        String id = "medtrajectory-to-" + s.id().toLowerCase(Locale.ROOT);
        ConceptMap cm = common(new ConceptMap(), snap, "ConceptMap", id, "MedTrajectoryTo" + camel(s.id()),
                "MedTrajectory concepts mapped to " + s.name(), date);
        cm.setDescription("Approved mappings in concept dictionary release " + snap.version() + ". Target licence: "
                + s.licence());
        Map<String, ReleaseSnapshot.Concept> concepts = snap.concepts().stream()
                .collect(Collectors.toMap(ReleaseSnapshot.Concept::id, Function.identity()));
        ConceptMap.ConceptMapGroupComponent g = cm.addGroup()
                .setSource(codeSystemUrl(snap.canonicalBase(), s.appliesTo())).setSourceVersion(snap.version())
                .setTarget(s.fhirSystem());
        if (s.release() != null) g.setTargetVersion(s.release());
        Map<String, ConceptMap.SourceElementComponent> elements = new java.util.LinkedHashMap<>();
        for (ReleaseSnapshot.Mapping m : snap.mappingsTo(s.id())) {
            ReleaseSnapshot.Concept c = concepts.get(m.conceptId());
            ConceptMap.SourceElementComponent e = elements.computeIfAbsent(m.conceptId(), k -> {
                ConceptMap.SourceElementComponent el = g.addElement().setCode(k);
                if (c != null) el.setDisplay(c.label());
                return el;
            });
            ConceptMapping.Predicate p = ConceptMapping.Predicate.valueOf(m.predicate());
            e.addTarget().setCode(m.code()).setDisplay(m.codeLabel())
                    .setEquivalence(Enumerations.ConceptMapEquivalence.fromCode(p.fhirR4()))
                    .setComment(p.curie());
        }
        return cm;
    }

    /** "SIDE_EFFECT" → "SideEffect", "stop_reason" → "StopReason", "HP" → "Hp". */
    static String camel(String s) {
        StringBuilder b = new StringBuilder();
        for (String part : s.toLowerCase(Locale.ROOT).split("[_\\-]")) {
            if (!part.isEmpty()) b.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1));
        }
        return b.toString();
    }

}
