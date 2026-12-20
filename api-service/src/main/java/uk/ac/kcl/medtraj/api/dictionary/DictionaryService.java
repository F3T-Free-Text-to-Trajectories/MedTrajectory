package uk.ac.kcl.medtraj.api.dictionary;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import uk.ac.kcl.medtraj.api.dictionary.ConceptMapping.Justification;
import uk.ac.kcl.medtraj.api.dictionary.ConceptMapping.Predicate;
import uk.ac.kcl.medtraj.api.dictionary.ConceptMapping.Status;
import uk.ac.kcl.medtraj.api.dictionary.DictionaryConcept.Kind;
import uk.ac.kcl.medtraj.api.ontology.MedicationConcept;
import uk.ac.kcl.medtraj.api.ontology.MedicationConceptRepository;
import uk.ac.kcl.medtraj.api.project.Project;
import uk.ac.kcl.medtraj.api.project.ProjectRepository;
import uk.ac.kcl.medtraj.api.user.AppUser;
import uk.ac.kcl.medtraj.core.model.ConceptIds;

import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The concept dictionary (docs/CONCEPT-DICTIONARY.md): concepts generated from the code and the medication ontology,
 * terminology packs loaded from each site's own downloads, mappings proposed by label matching and reviewed by
 * clinician-researchers, and frozen releases. Nothing here changes extraction, trajectories or the existing exports.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DictionaryService {

    private final DictionaryConceptRepository concepts;
    private final CodeSystemRepository systems;
    private final TerminologyCodeRepository codes;
    private final ConceptMappingRepository mappings;
    private final DictionaryReleaseRepository releases;
    private final MedicationConceptRepository medications;
    private final ProjectRepository projects;
    private final DictionaryProperties props;
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final uk.ac.kcl.medtraj.api.vocabulary.VocabularyService vocabulary;

    /** The open terminologies MedTrajectory binds to (section 4). Licensed packs (Appendix A) are not built in. */
    static final List<CodeSystemEntry> BUILT_IN = List.of(
            system("HP", "Human Phenotype Ontology", "http://human-phenotype-ontology.org",
                    "http://purl.obolibrary.org/obo/HP_", Kind.SIDE_EFFECT,
                    "HPO licence: the HPO Consortium is acknowledged and cited; HPO content is not modified. https://hpo.jax.org/license"),
            system("MONDO", "Mondo Disease Ontology", "http://purl.obolibrary.org/obo/mondo.owl",
                    "http://purl.obolibrary.org/obo/MONDO_", Kind.SIDE_EFFECT, "CC BY 4.0"),
            system("CHEBI", "Chemical Entities of Biological Interest (ChEBI)", "http://purl.obolibrary.org/obo/chebi.owl",
                    "http://purl.obolibrary.org/obo/CHEBI_", Kind.MEDICATION,
                    "CC BY 4.0 (confirm the exact terms before the first open release)"),
            system("DMD", "NHS Dictionary of Medicines and Devices (dm+d), virtual therapeutic moieties",
                    "http://snomed.info/sct", "http://snomed.info/id/", Kind.MEDICATION,
                    "Open Government Licence v3.0; downloaded by each site from NHS TRUD. dm+d identifiers are SNOMED CT "
                            + "UK Drug Extension identifiers, so FHIR codings use the SNOMED CT system URI."));

    private static CodeSystemEntry system(String id, String name, String fhir, String iri, Kind kind, String licence) {
        CodeSystemEntry s = new CodeSystemEntry();
        s.setId(id);
        s.setName(name);
        s.setFhirSystem(fhir);
        s.setIriPrefix(iri);
        s.setAppliesTo(kind);
        s.setLicence(licence);
        s.setOpen(true);
        return s;
    }

    // ------------------------------------------------------------------ DTOs

    public record ConceptDto(String id, String kind, String label, String definition, String valueSet, String status,
                             String replacedBy, String addedIn, List<MappingDto> mappings) {
    }

    public record SystemDto(String id, String name, String fhirSystem, String appliesTo, String licence, boolean open,
                            String loadedRelease, Instant loadedAt, int codeCount) {
        static SystemDto of(CodeSystemEntry s) {
            return new SystemDto(s.getId(), s.getName(), s.getFhirSystem(), s.getAppliesTo().name(), s.getLicence(),
                    s.isOpen(), s.getLoadedRelease(), s.getLoadedAt(), s.getCodeCount());
        }
    }

    public record CodeDto(String system, String code, String label, List<String> synonyms) {
        static CodeDto of(TerminologyCode c) {
            return new CodeDto(c.getSystemId(), c.getCode(), c.getLabel(), splitPipe(c.getSynonyms()));
        }
    }

    public record MappingDto(Long id, String conceptId, String conceptLabel, String systemId, String code,
                             String codeLabel, String predicate, String justification, String status,
                             String systemRelease, String author, String reviewer, String comment, Instant createdAt,
                             Instant reviewedAt) {
        static MappingDto of(ConceptMapping m, String conceptLabel) {
            return new MappingDto(m.getId(), m.getConceptId(), conceptLabel, m.getSystemId(), m.getCode(),
                    m.getCodeLabel(), m.getPredicate().name(), m.getJustification().name(), m.getStatus().name(),
                    m.getSystemRelease(), m.getAuthor(), m.getReviewer(), m.getComment(), m.getCreatedAt(),
                    m.getReviewedAt());
        }
    }

    public record MappingRequest(@NotBlank String conceptId, @NotBlank String systemId, @NotBlank String code,
                                 @NotNull Predicate predicate, @Size(max = 1000) String comment) {
    }

    public record ReviewRequest(@NotNull Status decision, Predicate predicate, @Size(max = 1000) String comment) {
    }

    public record ReleaseRequest(@NotBlank @Size(max = 30) String version, @Size(max = 2000) String notes) {
    }

    public record ReleaseDto(String version, Instant createdAt, String createdBy, String notes, String doi,
                             int concepts, int mappings, List<String> openSystems, List<String> localSystems) {
    }

    public record LoadResult(SystemDto system, int codes) {
    }

    // ------------------------------------------------------------------ concepts

    /**
     * Adds a concept for every medication, side-effect label and outcome value that has none, and keeps medication
     * labels in step with the ontology. Never deletes or renames a concept ID.
     */
    @Transactional
    public int syncConcepts() {
        Map<String, DictionaryConcept> existing = concepts.findAll().stream()
                .collect(Collectors.toMap(DictionaryConcept::getId, Function.identity()));
        int added = 0;
        for (MedicationConcept m : medications.findAll()) {
            DictionaryConcept c = existing.get(m.getId());
            if (c == null) {
                concepts.save(concept(m.getId(), Kind.MEDICATION, m.getName(), null));
                added++;
            } else if (c.getKind() == Kind.MEDICATION && !c.getLabel().equals(m.getName())) {
                c.setLabel(m.getName());
            }
        }
        for (ConceptIds.Generated g : ConceptIds.generated()) {
            if (!existing.containsKey(g.id())) {
                concepts.save(concept(g.id(), Kind.valueOf(g.kind()), g.label(), g.valueSet()));
                existing.put(g.id(), null);
                added++;
            }
        }
        // side effects and responses added to the vocabulary (Postgres) beyond the code's
        for (uk.ac.kcl.medtraj.api.vocabulary.VocabularyConcept v : vocabulary.concepts()) {
            if (existing.containsKey(v.getId())) continue;
            boolean response = v.getKind() == uk.ac.kcl.medtraj.api.vocabulary.VocabularyConcept.Kind.RESPONSE;
            concepts.save(concept(v.getId(), response ? Kind.OUTCOME : Kind.SIDE_EFFECT, v.getLabel(),
                    response ? ConceptIds.ValueSet.RESPONSE.id() : null));
            added++;
        }
        if (added > 0) log.info("Concept dictionary: added {} concepts", added);
        return added;
    }

    private static DictionaryConcept concept(String id, Kind kind, String label, String valueSet) {
        DictionaryConcept c = new DictionaryConcept();
        c.setId(id);
        c.setKind(kind);
        c.setLabel(label);
        c.setValueSet(valueSet);
        return c;
    }

    @Transactional(readOnly = true)
    public List<ConceptDto> listConcepts() {
        Map<String, List<MappingDto>> byConcept = new HashMap<>();
        if (props.isMappingsEnabled()) {
            for (ConceptMapping m : mappings.findAll()) {
                if (m.getStatus() == Status.REJECTED) continue;
                byConcept.computeIfAbsent(m.getConceptId(), k -> new ArrayList<>()).add(MappingDto.of(m, null));
            }
        }
        return concepts.findAllByOrderByKindAscIdAsc().stream()
                .map(c -> new ConceptDto(c.getId(), c.getKind().name(), c.getLabel(), c.getDefinition(), c.getValueSet(),
                        c.getStatus().name(), c.getReplacedBy(), c.getAddedIn(), byConcept.getOrDefault(c.getId(), List.of())))
                .toList();
    }

    // ------------------------------------------------------------------ code systems and packs

    /** Registers the built-in open terminologies; leaves loaded releases and site changes alone. */
    @Transactional
    public void ensureSystems() {
        for (CodeSystemEntry s : BUILT_IN) {
            if (!systems.existsById(s.getId())) {
                CodeSystemEntry copy = system(s.getId(), s.getName(), s.getFhirSystem(), s.getIriPrefix(),
                        s.getAppliesTo(), s.getLicence());
                systems.save(copy);
            }
        }
    }

    @Transactional(readOnly = true)
    public List<SystemDto> listSystems() {
        return systems.findAll().stream().sorted(Comparator.comparing(CodeSystemEntry::getId)).map(SystemDto::of).toList();
    }

    /** Replaces a system's codes with those in a download. The previous codes go; existing mappings stay. */
    @Transactional
    public LoadResult loadPack(String systemId, String release, InputStream file) throws IOException {
        CodeSystemEntry s = requireSystem(systemId);
        codes.deleteBySystem(s.getId());
        List<Object[]> batch = new ArrayList<>(1000);
        String sql = "insert into terminology_code (system_id, code, label, synonyms, parents) values (?, ?, ?, ?, ?)";
        Set<String> seen = new java.util.HashSet<>();
        PackParser.Result r = PackParser.parse(file, s.getId(), c -> {
            if (!seen.add(c.code())) return;
            batch.add(new Object[]{s.getId(), cut(c.code(), 100), cut(c.label(), 500),
                    cut(String.join("|", c.synonyms()), 4000), cut(String.join("|", c.parents()), 1000)});
            if (batch.size() == 1000) {
                jdbc.batchUpdate(sql, batch);
                batch.clear();
            }
        });
        if (!batch.isEmpty()) jdbc.batchUpdate(sql, batch);
        String version = release != null && !release.isBlank() ? release.trim() : r.statedRelease();
        if (version == null || version.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "The file does not state its release: give the release (e.g. 2025-05-06) when loading it");
        }
        if (seen.isEmpty()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "No " + s.getId() + " codes found in the file");
        s.setLoadedRelease(cut(version, 100));
        s.setLoadedAt(Instant.now());
        s.setCodeCount(seen.size());
        log.info("Loaded {} {} codes (release {})", seen.size(), s.getId(), version);
        return new LoadResult(SystemDto.of(s), seen.size());
    }

    @Transactional(readOnly = true)
    public List<CodeDto> searchCodes(String systemId, String q) {
        requireSystem(systemId);
        if (q == null || q.isBlank()) return List.of();
        return codes.search(systemId.toUpperCase(Locale.ROOT), "%" + q.trim().toLowerCase(Locale.ROOT) + "%", PageRequest.of(0, 25))
                .stream().map(CodeDto::of).toList();
    }

    private CodeSystemEntry requireSystem(String id) {
        return systems.findById(id == null ? "" : id.toUpperCase(Locale.ROOT))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown code system " + id));
    }

    // ------------------------------------------------------------------ mappings

    @Transactional(readOnly = true)
    public List<MappingDto> listMappings(String status, String systemId) {
        Map<String, String> labels = concepts.findAll().stream()
                .collect(Collectors.toMap(DictionaryConcept::getId, DictionaryConcept::getLabel));
        return mappings.findAllByOrderByConceptIdAscSystemIdAscCodeAsc().stream()
                .filter(m -> status == null || status.isBlank() || m.getStatus().name().equalsIgnoreCase(status))
                .filter(m -> systemId == null || systemId.isBlank() || m.getSystemId().equalsIgnoreCase(systemId))
                .map(m -> MappingDto.of(m, labels.get(m.getConceptId()))).toList();
    }

    /**
     * Proposes mappings by matching each concept's label and synonyms with the loaded codes' labels and synonyms
     * (case, spacing, punctuation and British/American "ae"/"oe" spellings ignored). A label-to-label match is proposed
     * as exact, any other as close; the reviewer confirms or changes it. A code already proposed, approved or rejected
     * for the concept is not proposed again.
     */
    @Transactional
    public int propose(String systemId, String username) {
        CodeSystemEntry s = requireSystem(systemId);
        if (s.getLoadedRelease() == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Load a " + s.getId() + " pack first");
        }
        Map<String, List<TerminologyCode>> byLabel = new HashMap<>();
        Map<String, List<TerminologyCode>> bySynonym = new HashMap<>();
        for (TerminologyCode c : codes.findBySystemId(s.getId())) {
            byLabel.computeIfAbsent(normalise(c.getLabel()), k -> new ArrayList<>()).add(c);
            for (String syn : splitPipe(c.getSynonyms())) bySynonym.computeIfAbsent(normalise(syn), k -> new ArrayList<>()).add(c);
        }
        Map<String, MedicationConcept> meds = medications.findAll().stream()
                .collect(Collectors.toMap(MedicationConcept::getId, Function.identity()));
        Map<String, List<String>> plainPhrases = vocabulary.plainPhrases();
        int proposed = 0;
        for (DictionaryConcept concept : concepts.findByKind(s.getAppliesTo())) {
            if (concept.getStatus() != DictionaryConcept.Status.ACTIVE) continue;
            String label = normalise(concept.getLabel());
            Map<String, Predicate> found = new java.util.LinkedHashMap<>();
            Map<String, TerminologyCode> codeOf = new HashMap<>();
            for (String term : termsOf(concept, meds.get(concept.getId()), plainPhrases.getOrDefault(concept.getId(), List.of()))) {
                String t = normalise(term);
                boolean conceptLabel = t.equals(label);
                for (TerminologyCode c : byLabel.getOrDefault(t, List.of())) {
                    codeOf.put(c.getCode(), c);
                    found.merge(c.getCode(), conceptLabel ? Predicate.EXACT : Predicate.CLOSE, DictionaryService::stronger);
                }
                for (TerminologyCode c : bySynonym.getOrDefault(t, List.of())) {
                    codeOf.put(c.getCode(), c);
                    found.merge(c.getCode(), Predicate.CLOSE, DictionaryService::stronger);
                }
            }
            int perConcept = 0;
            for (Map.Entry<String, Predicate> e : found.entrySet()) {
                if (perConcept == 5) break;
                if (mappings.existsByConceptIdAndSystemIdAndCode(concept.getId(), s.getId(), e.getKey())) continue;
                TerminologyCode c = codeOf.get(e.getKey());
                ConceptMapping m = new ConceptMapping();
                m.setConceptId(concept.getId());
                m.setSystemId(s.getId());
                m.setCode(c.getCode());
                m.setCodeLabel(c.getLabel());
                m.setPredicate(e.getValue());
                m.setJustification(Justification.LEXICAL);
                m.setSystemRelease(s.getLoadedRelease());
                m.setAuthor(username);
                mappings.save(m);
                proposed++;
                perConcept++;
            }
        }
        return proposed;
    }

    private static Predicate stronger(Predicate a, Predicate b) {
        return a.ordinal() <= b.ordinal() ? a : b;
    }

    /** The names a concept goes by: its label, the parts of "A / B" labels, medication synonyms, plain vocabulary phrases. */
    static List<String> termsOf(DictionaryConcept c, MedicationConcept med, List<String> phrases) {
        Set<String> terms = new LinkedHashSet<>();
        terms.add(c.getLabel());
        if (c.getLabel().contains("/")) for (String part : c.getLabel().split("/")) terms.add(part.trim());
        if (med != null) terms.addAll(med.getSynonyms());
        if (c.getKind() == Kind.SIDE_EFFECT) terms.addAll(phrases);
        terms.removeIf(String::isBlank);
        return List.copyOf(terms);
    }

    static String normalise(String s) {
        return s.toLowerCase(Locale.ROOT).replace("ae", "e").replace("oe", "e")
                .replaceAll("[^a-z0-9]+", " ").trim();
    }

    @Transactional
    public MappingDto addMapping(MappingRequest r, AppUser user) {
        requireEditorOrReviewer(user);
        DictionaryConcept concept = concepts.findById(r.conceptId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown concept " + r.conceptId()));
        CodeSystemEntry s = requireSystem(r.systemId());
        if (concept.getKind() != s.getAppliesTo()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    s.getId() + " is mapped to " + s.getAppliesTo().name().toLowerCase(Locale.ROOT).replace('_', '-') + " concepts");
        }
        TerminologyCode code = codes.findBySystemIdAndCode(s.getId(), r.code().trim())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        r.code() + " is not in the loaded " + s.getId() + " release"));
        if (mappings.existsByConceptIdAndSystemIdAndCode(concept.getId(), s.getId(), code.getCode())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This mapping already exists");
        }
        ConceptMapping m = new ConceptMapping();
        m.setConceptId(concept.getId());
        m.setSystemId(s.getId());
        m.setCode(code.getCode());
        m.setCodeLabel(code.getLabel());
        m.setPredicate(r.predicate());
        m.setJustification(Justification.MANUAL);
        m.setSystemRelease(s.getLoadedRelease());
        m.setAuthor(user.getUsername());
        m.setComment(r.comment());
        return MappingDto.of(mappings.save(m), concept.getLabel());
    }

    /** Approves or rejects a mapping (mapping reviewers only). Returns the before and after values for the audit log. */
    @Transactional
    public String[] review(Long id, ReviewRequest r, AppUser user) {
        if (!user.isMappingReviewer()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only mapping reviewers can approve or reject mappings");
        }
        if (r.decision() == Status.PROPOSED) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Approve or reject");
        ConceptMapping m = mappings.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        String before = describe(m);
        m.setStatus(r.decision());
        if (r.predicate() != null) m.setPredicate(r.predicate());
        if (r.comment() != null && !r.comment().isBlank()) m.setComment(r.comment().trim());
        m.setReviewer(user.getUsername());
        m.setReviewedAt(Instant.now());
        return new String[]{before, describe(m)};
    }

    static String describe(ConceptMapping m) {
        String code = m.getCode().contains(":") ? m.getCode() : m.getSystemId() + ":" + m.getCode();
        return m.getConceptId() + " " + m.getPredicate().curie() + " " + code
                + " [" + m.getStatus() + "]";
    }

    private static void requireEditorOrReviewer(AppUser user) {
        if (!user.isAdmin() && !user.isMappingReviewer()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only dictionary editors and mapping reviewers can add mappings");
        }
    }

    // ------------------------------------------------------------------ releases

    /** Freezes the concepts and approved mappings as a release (versions only go up: major.minor.patch). */
    @Transactional
    public ReleaseDto createRelease(ReleaseRequest r, String username) {
        String version = r.version().trim();
        if (!version.matches("\\d+\\.\\d+\\.\\d+")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Use a version like 1.0.0");
        }
        if (releases.existsById(version)) throw new ResponseStatusException(HttpStatus.CONFLICT, "Release " + version + " exists");
        for (DictionaryRelease existing : releases.findAll()) {
            if (compareVersions(existing.getVersion(), version) >= 0) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Version must be later than release " + existing.getVersion());
            }
        }
        if (props.placeholderBase()) {
            log.warn("Dictionary release {} uses the placeholder FHIR canonical base {}: set FHIR_CANONICAL_BASE before "
                    + "publishing a release", version, DictionaryProperties.PLACEHOLDER_BASE);
        }
        syncConcepts();
        for (DictionaryConcept c : concepts.findAll()) if (c.getAddedIn() == null) c.setAddedIn(version);
        ReleaseSnapshot snap = buildSnapshot(version);
        DictionaryRelease rel = new DictionaryRelease();
        rel.setVersion(version);
        rel.setCreatedBy(username);
        rel.setNotes(r.notes());
        rel.setCreatedAt(snap.createdAt());
        try {
            rel.setSnapshot(mapper.writeValueAsString(snap));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
        releases.save(rel);
        return toDto(rel, snap);
    }

    ReleaseSnapshot buildSnapshot(String version) {
        List<ReleaseSnapshot.Concept> cs = concepts.findAllByOrderByKindAscIdAsc().stream()
                .map(c -> new ReleaseSnapshot.Concept(c.getId(), c.getKind().name(), c.getLabel(), c.getDefinition(),
                        c.getValueSet(), c.getStatus().name(), c.getReplacedBy(), c.getAddedIn()))
                .toList();
        List<ReleaseSnapshot.CodeSystemInfo> ss = systems.findAll().stream()
                .sorted(Comparator.comparing(CodeSystemEntry::getId))
                .map(s -> new ReleaseSnapshot.CodeSystemInfo(s.getId(), s.getName(), s.getFhirSystem(), s.getIriPrefix(),
                        s.getAppliesTo().name(), s.getLicence(), s.isOpen(), s.getLoadedRelease()))
                .toList();
        List<ReleaseSnapshot.Mapping> ms = mappings.findByStatus(Status.APPROVED).stream()
                .sorted(Comparator.comparing(ConceptMapping::getConceptId).thenComparing(ConceptMapping::getSystemId)
                        .thenComparing(ConceptMapping::getCode))
                .map(m -> new ReleaseSnapshot.Mapping(m.getConceptId(), m.getSystemId(), m.getCode(), m.getCodeLabel(),
                        m.getPredicate().name(), m.getJustification().name(), m.getAuthor(), m.getReviewer(),
                        m.getReviewedAt(), m.getSystemRelease(), m.getComment()))
                .toList();
        return new ReleaseSnapshot(version, Instant.now(), props.getCanonicalBase(), medtrajectoryVersion(), cs, ss, ms);
    }

    public static String medtrajectoryVersion() {
        String v = DictionaryService.class.getPackage().getImplementationVersion();
        return v == null ? "development" : v;
    }

    static int compareVersions(String a, String b) {
        String[] x = a.split("\\.");
        String[] y = b.split("\\.");
        for (int i = 0; i < 3; i++) {
            int c = Integer.compare(Integer.parseInt(x[i]), Integer.parseInt(y[i]));
            if (c != 0) return c;
        }
        return 0;
    }

    @Transactional(readOnly = true)
    public List<ReleaseDto> listReleases() {
        return releases.findAll().stream()
                .sorted((a, b) -> compareVersions(b.getVersion(), a.getVersion()))
                .map(r -> toDto(r, read(r))).toList();
    }

    @Transactional(readOnly = true)
    public ReleaseSnapshot snapshot(String version) {
        return read(releases.findById(version)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown dictionary release " + version)));
    }

    @Transactional
    public ReleaseDto setDoi(String version, String doi) {
        DictionaryRelease r = releases.findById(version).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        r.setDoi(doi == null || doi.isBlank() ? null : doi.trim());
        return toDto(r, read(r));
    }

    private ReleaseSnapshot read(DictionaryRelease r) {
        try {
            return mapper.readValue(r.getSnapshot(), ReleaseSnapshot.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Unreadable dictionary release " + r.getVersion(), e);
        }
    }

    private static ReleaseDto toDto(DictionaryRelease r, ReleaseSnapshot s) {
        return new ReleaseDto(r.getVersion(), r.getCreatedAt(), r.getCreatedBy(), r.getNotes(), r.getDoi(),
                s.concepts().size(), s.mappings().size(),
                s.systems().stream().filter(x -> x.open() && !s.mappingsTo(x.id()).isEmpty()).map(ReleaseSnapshot.CodeSystemInfo::id).toList(),
                s.systems().stream().filter(x -> !x.open() && !s.mappingsTo(x.id()).isEmpty()).map(ReleaseSnapshot.CodeSystemInfo::id).toList());
    }

    // ------------------------------------------------------------------ projects

    /** The release a project's mapped exports use; a project moves to a new release deliberately. */
    @Transactional
    public String setProjectRelease(Long projectId, String version) {
        Project p = projects.findById(projectId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        String v = version == null || version.isBlank() ? null : version.trim();
        if (v != null && !releases.existsById(v)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown dictionary release " + v);
        }
        p.setDictionaryVersion(v);
        return v;
    }

    /** The snapshot a project's mapped and FHIR exports use, or null when it has not chosen a release. */
    @Transactional(readOnly = true)
    public ReleaseSnapshot projectSnapshot(Long projectId) {
        Project p = projects.findById(projectId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        return p.getDictionaryVersion() == null ? null : snapshot(p.getDictionaryVersion());
    }

    // ------------------------------------------------------------------ helpers

    static List<String> splitPipe(String s) {
        if (s == null || s.isBlank()) return List.of();
        return List.of(s.split("\\|"));
    }

    private static String cut(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
