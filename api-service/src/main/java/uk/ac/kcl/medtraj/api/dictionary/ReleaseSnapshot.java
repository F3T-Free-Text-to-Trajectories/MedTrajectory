package uk.ac.kcl.medtraj.api.dictionary;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Everything a dictionary release froze: its concepts, the code systems with the release of each that was loaded,
 * and the approved mappings. Stored as JSON on {@link DictionaryRelease} and read back for mapped exports, the open
 * release files and the FHIR package, so all three always agree.
 */
public record ReleaseSnapshot(String version, Instant createdAt, String canonicalBase, String medtrajectoryVersion,
                              List<Concept> concepts, List<CodeSystemInfo> systems, List<Mapping> mappings) {

    public record Concept(String id, String kind, String label, String definition, String valueSet, String status,
                          String replacedBy, String addedIn) {
    }

    public record CodeSystemInfo(String id, String name, String fhirSystem, String iriPrefix, String appliesTo,
                                 String licence, boolean open, String release) {

        /** "HP:0002360" stays as it is; a bare code ("776935008") gets the system prefix: "DMD:776935008". */
        public String curie(String code) {
            return code.contains(":") ? code : id + ":" + code;
        }

        public String iri(String code) {
            return iriPrefix + (code.contains(":") ? code.substring(code.indexOf(':') + 1) : code);
        }
    }

    public record Mapping(String conceptId, String systemId, String code, String codeLabel, String predicate,
                          String justification, String author, String reviewer, Instant reviewedAt,
                          String systemRelease, String comment) {
    }

    /** Preference when a concept has more than one mapping to a system: exact first, related last. */
    private static final List<String> PREFERENCE = List.of("EXACT", "CLOSE", "NARROW", "BROAD", "RELATED");

    /**
     * Side-effect concept ids by label, case-insensitively: mentions record a side effect by its label ("Weight gain").
     * "Other: ..." findings and side effects added after this release have none.
     */
    public Map<String, String> sideEffectIdsByLabel() {
        Map<String, String> out = new java.util.TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (Concept c : concepts) if ("SIDE_EFFECT".equals(c.kind())) out.putIfAbsent(c.label(), c.id());
        return out;
    }

    public Optional<CodeSystemInfo> system(String id) {
        return systems.stream().filter(s -> s.id().equalsIgnoreCase(id)).findFirst();
    }

    /** Each concept's preferred mapping to one system (used where a column holds one code per concept). */
    public Map<String, Mapping> primaryMappings(String systemId) {
        Map<String, List<Mapping>> by = new HashMap<>();
        for (Mapping m : mappings) {
            if (m.systemId().equalsIgnoreCase(systemId)) by.computeIfAbsent(m.conceptId(), k -> new ArrayList<>()).add(m);
        }
        Map<String, Mapping> out = new HashMap<>();
        by.forEach((concept, ms) -> out.put(concept, ms.stream()
                .min(Comparator.comparingInt((Mapping m) -> PREFERENCE.indexOf(m.predicate())).thenComparing(Mapping::code))
                .orElseThrow()));
        return out;
    }

    public List<Mapping> mappingsTo(String systemId) {
        return mappings.stream().filter(m -> m.systemId().equalsIgnoreCase(systemId)).toList();
    }

    /** Only the systems whose mappings may be published, and only their mappings. */
    public ReleaseSnapshot openOnly() {
        List<CodeSystemInfo> open = systems.stream().filter(CodeSystemInfo::open).toList();
        List<Mapping> ms = mappings.stream()
                .filter(m -> open.stream().anyMatch(s -> s.id().equals(m.systemId()))).toList();
        return new ReleaseSnapshot(version, createdAt, canonicalBase, medtrajectoryVersion, concepts, open, ms);
    }
}
