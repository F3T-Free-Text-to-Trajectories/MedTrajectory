package uk.ac.kcl.medtraj.api.vocabulary;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uk.ac.kcl.medtraj.common.pipeline.VocabularySnapshot;
import uk.ac.kcl.medtraj.core.model.ConceptIds;
import uk.ac.kcl.medtraj.core.model.ResponseCategory;
import uk.ac.kcl.medtraj.core.nlp.Vocabulary;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The deployment's side-effect and response vocabulary, kept in Postgres (docs/EDITABLE-CONCEPTS.md).
 * System concepts and their patterns are seeded from the code at every start; administrators' additions are kept.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class VocabularyService {

    private final VocabularyConceptRepository concepts;
    private final VocabularyPhraseRepository phrases;
    private final VocabularyStateRepository states;

    public record PhraseDto(Long id, String text, String type, boolean system, boolean active) {
    }

    public record ConceptDto(String id, String kind, String label, String definition, boolean system, boolean active,
                             List<PhraseDto> phrases) {
    }

    public record VocabularyDto(int version, List<ConceptDto> concepts) {
    }

    /**
     * Brings the system concepts and patterns in line with the code: adds what is missing, puts patterns in the code's
     * order, and switches off what the code no longer has. Never deletes, never re-activates (an administrator may
     * have switched a pattern off), never touches administrators' additions. Raises the version if anything changed.
     *
     * @return whether anything changed
     */
    @Transactional
    public boolean seed() {
        Map<String, VocabularyConcept> byId = concepts.findAll().stream()
                .collect(Collectors.toMap(VocabularyConcept::getId, Function.identity()));
        Map<String, VocabularyPhrase> systemPatterns = new HashMap<>();
        for (VocabularyPhrase p : phrases.findAll()) {
            if (p.isSystem()) systemPatterns.put(p.getConceptId() + "\u0000" + p.getText(), p);
        }
        Set<String> seenConcepts = new HashSet<>();
        Set<Long> seenPatterns = new HashSet<>();
        boolean[] changed = {false};
        int position = 0;
        for (Vocabulary.Term t : Vocabulary.builtInSideEffects()) {
            String id = ConceptIds.sideEffect(t.value());
            ensureConcept(byId, id, VocabularyConcept.Kind.SIDE_EFFECT, t.value(), changed);
            seenConcepts.add(id);
            seenPatterns.add(ensurePattern(systemPatterns, id, t.regex(), position++, changed).getId());
        }
        for (Vocabulary.Term t : Vocabulary.builtInResponses()) {
            ResponseCategory value = ResponseCategory.valueOf(t.value());
            String id = ConceptIds.outcome(ConceptIds.ValueSet.RESPONSE, value);
            ensureConcept(byId, id, VocabularyConcept.Kind.RESPONSE, ConceptIds.label(value), changed);
            seenConcepts.add(id);
            seenPatterns.add(ensurePattern(systemPatterns, id, t.regex(), position++, changed).getId());
        }
        for (VocabularyConcept c : byId.values()) {
            if (c.isSystem() && c.isActive() && !seenConcepts.contains(c.getId())) {
                c.setActive(false);
                c.setUpdatedAt(Instant.now());
                changed[0] = true;
            }
        }
        for (VocabularyPhrase p : systemPatterns.values()) {
            if (p.isActive() && !seenPatterns.contains(p.getId())) {
                p.setActive(false);
                changed[0] = true;
            }
        }
        boolean first = states.findById(VocabularyState.ID).isEmpty();
        if (changed[0] || first) {
            int v = bumpVersion();
            log.info("Vocabulary seeded from the code: version {}", v);
        }
        return changed[0];
    }

    private void ensureConcept(Map<String, VocabularyConcept> byId, String id, VocabularyConcept.Kind kind, String label,
                               boolean[] changed) {
        if (byId.containsKey(id)) return;
        VocabularyConcept c = new VocabularyConcept();
        c.setId(id);
        c.setKind(kind);
        c.setLabel(label);
        c.setSystem(true);
        c.setCreatedBy("system");
        byId.put(id, concepts.save(c));
        changed[0] = true;
    }

    private VocabularyPhrase ensurePattern(Map<String, VocabularyPhrase> existing, String conceptId, String regex,
                                           int position, boolean[] changed) {
        VocabularyPhrase p = existing.get(conceptId + "\u0000" + regex);
        if (p == null) {
            p = new VocabularyPhrase();
            p.setConceptId(conceptId);
            p.setText(regex);
            p.setType(VocabularyPhrase.Type.PATTERN);
            p.setSystem(true);
            p.setPosition(position);
            p.setCreatedBy("system");
            p = phrases.save(p);
            existing.put(conceptId + "\u0000" + regex, p);
            changed[0] = true;
        } else if (p.getPosition() != position) {
            p.setPosition(position);
            changed[0] = true;
        }
        return p;
    }

    /** Raises the version, so extraction workers fetch the changed vocabulary. */
    int bumpVersion() {
        VocabularyState s = states.findById(VocabularyState.ID).orElseGet(VocabularyState::new);
        s.setVersion(s.getVersion() + 1);
        s.setChangedAt(Instant.now());
        return states.save(s).getVersion();
    }

    @Transactional(readOnly = true)
    public int version() {
        return states.findById(VocabularyState.ID).map(VocabularyState::getVersion).orElse(0);
    }

    /** What the extraction service matches: the active phrases of the active concepts, in matching order. */
    @Transactional(readOnly = true)
    public VocabularySnapshot snapshot() {
        Map<String, VocabularyConcept> active = concepts.findAll().stream().filter(VocabularyConcept::isActive)
                .collect(Collectors.toMap(VocabularyConcept::getId, Function.identity()));
        List<Vocabulary.Term> sideEffects = new ArrayList<>();
        List<Vocabulary.Term> responses = new ArrayList<>();
        for (VocabularyPhrase p : phrases.findAllByOrderByPositionAscIdAsc()) {
            VocabularyConcept c = active.get(p.getConceptId());
            if (c == null || !p.isActive()) continue;
            Vocabulary.Term t = new Vocabulary.Term(c.matchValue(), p.regex());
            (c.getKind() == VocabularyConcept.Kind.SIDE_EFFECT ? sideEffects : responses).add(t);
        }
        return new VocabularySnapshot(version(), sideEffects, responses);
    }

    /** Every concept with its phrases, for the UI and the concept dictionary. */
    @Transactional(readOnly = true)
    public VocabularyDto list() {
        Map<String, List<PhraseDto>> byConcept = new HashMap<>();
        for (VocabularyPhrase p : phrases.findAllByOrderByPositionAscIdAsc()) {
            byConcept.computeIfAbsent(p.getConceptId(), k -> new ArrayList<>())
                    .add(new PhraseDto(p.getId(), p.getText(), p.getType().name(), p.isSystem(), p.isActive()));
        }
        List<ConceptDto> out = concepts.findAllByOrderByKindAscIdAsc().stream()
                .map(c -> new ConceptDto(c.getId(), c.getKind().name(), c.getLabel(), c.getDefinition(), c.isSystem(),
                        c.isActive(), byConcept.getOrDefault(c.getId(), List.of())))
                .toList();
        return new VocabularyDto(version(), out);
    }

    /**
     * Each concept's active phrases that are plain words (admin phrases, and built-in patterns with no regular-expression
     * syntax), for proposing terminology mappings by name.
     */
    @Transactional(readOnly = true)
    public Map<String, List<String>> plainPhrases() {
        Map<String, List<String>> out = new HashMap<>();
        for (VocabularyPhrase p : phrases.findAllByOrderByPositionAscIdAsc()) {
            if (!p.isActive()) continue;
            if (p.getType() == VocabularyPhrase.Type.PHRASE || p.getText().matches("[a-z0-9 '\\-]+")) {
                out.computeIfAbsent(p.getConceptId(), k -> new ArrayList<>()).add(p.getText());
            }
        }
        return out;
    }

    /** Side-effect ids by label, case-insensitively, for coding the side effects mentions record by label. */
    @Transactional(readOnly = true)
    public Map<String, String> sideEffectIdsByLabel() {
        Map<String, String> out = new java.util.TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (VocabularyConcept c : concepts.findAll()) {
            if (c.getKind() == VocabularyConcept.Kind.SIDE_EFFECT) out.putIfAbsent(c.getLabel(), c.getId());
        }
        return out;
    }

    /** The concepts, for the concept dictionary (side effects and responses). */
    @Transactional(readOnly = true)
    public List<VocabularyConcept> concepts() {
        return concepts.findAllByOrderByKindAscIdAsc();
    }
}
