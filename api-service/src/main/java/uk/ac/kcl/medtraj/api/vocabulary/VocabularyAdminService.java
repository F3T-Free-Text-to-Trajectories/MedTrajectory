package uk.ac.kcl.medtraj.api.vocabulary;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import uk.ac.kcl.medtraj.api.dictionary.ConceptMappingRepository;
import uk.ac.kcl.medtraj.api.dictionary.DictionaryConcept;
import uk.ac.kcl.medtraj.api.dictionary.DictionaryConceptRepository;
import uk.ac.kcl.medtraj.api.ontology.MedicationConcept;
import uk.ac.kcl.medtraj.api.ontology.MedicationConceptRepository;
import uk.ac.kcl.medtraj.core.model.ConceptIds;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Administrators' changes to the side-effect and response vocabulary (docs/EDITABLE-CONCEPTS.md, phase 3). Every
 * change raises the vocabulary version, so notes extracted afterwards use it; existing results change only when a
 * project re-extracts. Each method returns a description of the change for the audit log.
 */
@Service
@RequiredArgsConstructor
public class VocabularyAdminService {

    /** Words that would match almost any sentence; refused as phrases on their own. */
    static final Set<String> STOP_WORDS = Set.of("the", "and", "with", "for", "not", "was", "has", "had", "her", "his",
            "him", "she", "they", "them", "this", "that", "patient", "reports", "reported", "feels", "feeling", "felt",
            "side", "effect", "effects", "drug", "drugs", "medication", "medications", "dose", "some", "any", "very",
            "good", "bad", "well", "better", "worse");

    private final VocabularyConceptRepository concepts;
    private final VocabularyPhraseRepository phrases;
    private final VocabularyService vocabulary;
    private final MedicationConceptRepository medications;
    private final DictionaryConceptRepository dictionaryConcepts;
    private final ConceptMappingRepository mappings;
    private final VocabularyUsage usage;

    public record NewSideEffect(String label, String definition, List<String> phrases) {
    }

    public record ConceptChange(String label, String definition) {
    }

    // ------------------------------------------------------------------ side effects

    /** Adds a side effect with at least one phrase. Its id is made from the label and never changes. */
    @Transactional
    public String addSideEffect(NewSideEffect r, String username) {
        String label = cleanLabel(r.label());
        String id = ConceptIds.sideEffect(label);
        if (id.isEmpty()) throw bad("The label needs letters or digits");
        if (concepts.existsById(id) || labelTaken(label, null)) {
            throw bad("There is already a side effect called \"" + label + "\"");
        }
        if (dictionaryConcepts.existsById(id)) throw bad("The concept dictionary already has a concept " + id);
        List<String> texts = r.phrases() == null ? List.of() : r.phrases().stream()
                .map(VocabularyAdminService::cleanPhrase).filter(t -> !t.isEmpty()).distinct().toList();
        if (texts.isEmpty()) throw bad("Add at least one phrase that finds it in notes");
        VocabularyConcept c = new VocabularyConcept();
        c.setId(id);
        c.setKind(VocabularyConcept.Kind.SIDE_EFFECT);
        c.setLabel(label);
        c.setDefinition(blankToNull(r.definition()));
        c.setSystem(false);
        c.setCreatedBy(username);
        for (String t : texts) checkPhrase(t, c, texts);
        concepts.save(c);
        for (String t : texts) savePhrase(c, t, username);
        syncDictionary(c);
        vocabulary.bumpVersion();
        return id + " (\"" + label + "\") with phrases " + texts;
    }

    /** Edits a concept's definition, and an added side effect's label before any note or release uses it. */
    @Transactional
    public String updateConcept(String id, ConceptChange r, String username) {
        VocabularyConcept c = concept(id);
        List<String> changes = new ArrayList<>();
        if (r.label() != null && !r.label().strip().equals(c.getLabel())) {
            String label = cleanLabel(r.label());
            if (c.isSystem()) throw bad("A built-in concept's label cannot change");
            if (labelTaken(label, c.getId())) throw bad("There is already a side effect called \"" + label + "\"");
            requireUnused(c, "renamed");
            changes.add("label \"" + c.getLabel() + "\" -> \"" + label + "\"");
            c.setLabel(label);
        }
        String def = blankToNull(r.definition());
        if (r.definition() != null && !java.util.Objects.equals(def, c.getDefinition())) {
            changes.add("definition changed");
            c.setDefinition(def);
        }
        if (changes.isEmpty()) return id + ": no change";
        c.setUpdatedAt(Instant.now());
        concepts.save(c);
        syncDictionary(c);
        if (changes.stream().anyMatch(x -> x.startsWith("label"))) vocabulary.bumpVersion();
        return id + ": " + String.join("; ", changes);
    }

    /** Switches an added side effect off (or on again). Built-in concepts stay active. */
    @Transactional
    public String setConceptActive(String id, boolean active, String username) {
        VocabularyConcept c = concept(id);
        if (c.isSystem()) throw bad("Built-in concepts cannot be deactivated");
        if (c.isActive() == active) return id + ": already " + (active ? "active" : "inactive");
        if (active && labelTaken(c.getLabel(), c.getId())) {
            throw bad("Another active side effect is now called \"" + c.getLabel() + "\"");
        }
        c.setActive(active);
        c.setUpdatedAt(Instant.now());
        concepts.save(c);
        syncDictionary(c);
        vocabulary.bumpVersion();
        return id + (active ? " reactivated" : " deactivated");
    }

    /** Deletes an added side effect that no note, release or mapping has used; otherwise deactivate it. */
    @Transactional
    public String deleteConcept(String id, String username) {
        VocabularyConcept c = concept(id);
        if (c.isSystem()) throw bad("Built-in concepts cannot be deleted");
        requireUnused(c, "deleted");
        if (mappings.existsByConceptId(id)) throw bad("It has terminology mappings; deactivate it instead");
        List<VocabularyPhrase> own = phrases.findAll().stream().filter(p -> p.getConceptId().equals(id)).toList();
        phrases.deleteAll(own);
        concepts.delete(c);
        dictionaryConcepts.findById(id).ifPresent(dictionaryConcepts::delete);
        vocabulary.bumpVersion();
        return id + " (\"" + c.getLabel() + "\") deleted with phrases "
                + own.stream().map(VocabularyPhrase::getText).toList();
    }

    // ------------------------------------------------------------------ phrases

    /** Adds a plain-text phrase to any concept, built-in or added. */
    @Transactional
    public String addPhrase(String conceptId, String text, String username) {
        VocabularyConcept c = concept(conceptId);
        if (!c.isActive()) throw bad("Reactivate the side effect before adding phrases");
        String t = cleanPhrase(text);
        checkPhrase(t, c, List.of());
        VocabularyPhrase p = savePhrase(c, t, username);
        vocabulary.bumpVersion();
        return conceptId + ": phrase #" + p.getId() + " \"" + t + "\" added";
    }

    /** Switches a phrase or built-in pattern off, or on again. */
    @Transactional
    public String setPhraseActive(long phraseId, boolean active, String username) {
        VocabularyPhrase p = phrase(phraseId);
        if (p.isActive() == active) return "phrase #" + phraseId + ": already " + (active ? "on" : "off");
        if (active) {
            VocabularyConcept c = concept(p.getConceptId());
            if (p.getType() == VocabularyPhrase.Type.PHRASE) checkPhrase(p.getText(), c, List.of(), p.getId());
            else checkPatternAgainstPhrases(p, c);
        }
        p.setActive(active);
        phrases.save(p);
        vocabulary.bumpVersion();
        return p.getConceptId() + ": " + (p.isSystem() ? "built-in pattern" : "phrase") + " #" + phraseId
                + " \"" + p.getText() + "\" switched " + (active ? "on" : "off");
    }

    /** Removes an administrator's phrase. Built-in patterns are switched off instead. */
    @Transactional
    public String deletePhrase(long phraseId, String username) {
        VocabularyPhrase p = phrase(phraseId);
        if (p.isSystem()) throw bad("Built-in patterns cannot be removed; switch them off instead");
        phrases.delete(p);
        if (p.isActive()) vocabulary.bumpVersion();
        return p.getConceptId() + ": phrase #" + phraseId + " \"" + p.getText() + "\" removed";
    }

    // ------------------------------------------------------------------ safeguards

    private void checkPhrase(String t, VocabularyConcept target, List<String> siblings) {
        checkPhrase(t, target, siblings, null);
    }

    /**
     * Refuses a phrase that would damage extraction: too short, a common word, a medication name, or one another
     * concept's phrase already finds (which would make one wording count as two things).
     */
    void checkPhrase(String t, VocabularyConcept target, List<String> siblings, Long self) {
        if (t.length() < 3) throw bad("\"" + t + "\" is too short: phrases need at least 3 characters");
        if (STOP_WORDS.contains(t)) throw bad("\"" + t + "\" is too common a word to be a phrase on its own");
        if (!t.matches(".*\\p{L}.*")) throw bad("\"" + t + "\" needs at least one letter");
        if (siblings.stream().filter(t::equals).count() > 1) throw bad("\"" + t + "\" is listed twice");
        for (MedicationConcept m : medications.findAll()) {
            List<String> names = new ArrayList<>(m.getSynonyms());
            names.add(m.getName());
            for (String n : names) {
                if (n == null || n.isBlank()) continue;
                if (Pattern.compile("(?<![\\p{L}\\p{N}])" + Pattern.quote(n.toLowerCase(Locale.ROOT)) + "(?![\\p{L}\\p{N}])")
                        .matcher(t).find()) {
                    throw bad("\"" + t + "\" contains the medication name \"" + n + "\" (" + m.getName() + ")");
                }
            }
        }
        Map<String, VocabularyConcept> byId = concepts.findAll().stream()
                .collect(Collectors.toMap(VocabularyConcept::getId, Function.identity()));
        Pattern mine = Pattern.compile(uk.ac.kcl.medtraj.core.nlp.Vocabulary.phraseRegex(t), Pattern.CASE_INSENSITIVE);
        for (VocabularyPhrase p : phrases.findAll()) {
            if (!p.isActive() || p.getId().equals(self)) continue;
            VocabularyConcept owner = byId.get(p.getConceptId());
            if (owner == null || !owner.isActive()) continue;
            boolean same = Pattern.compile(p.regex(), Pattern.CASE_INSENSITIVE).matcher(t).matches()
                    || (p.getType() == VocabularyPhrase.Type.PHRASE && mine.matcher(p.getText()).matches());
            if (!same) continue;
            if (owner.getId().equals(target.getId())) throw bad("\"" + t + "\" is already found for " + owner.getLabel());
            throw bad("\"" + t + "\" is already found for " + describe(owner) + " (\"" + p.getText()
                    + "\"); one wording cannot count as two things");
        }
    }

    /** A built-in pattern switched back on must not find a phrase an administrator has since given another concept. */
    private void checkPatternAgainstPhrases(VocabularyPhrase pattern, VocabularyConcept target) {
        Pattern regex = Pattern.compile(pattern.regex(), Pattern.CASE_INSENSITIVE);
        Map<String, VocabularyConcept> byId = concepts.findAll().stream()
                .collect(Collectors.toMap(VocabularyConcept::getId, Function.identity()));
        for (VocabularyPhrase p : phrases.findAll()) {
            VocabularyConcept owner = byId.get(p.getConceptId());
            if (!p.isActive() || p.getType() != VocabularyPhrase.Type.PHRASE || owner == null || !owner.isActive()
                    || owner.getId().equals(target.getId())) continue;
            if (regex.matcher(p.getText()).matches()) {
                throw bad("Switching it on would find \"" + p.getText() + "\", now a phrase of " + describe(owner)
                        + "; remove that phrase first");
            }
        }
    }

    private void requireUnused(VocabularyConcept c, String what) {
        long n = usage.mentions(c.getLabel());
        if (n > 0) throw bad("It cannot be " + what + ": " + n + " mention" + (n == 1 ? "" : "s") + " record it"
                + "; deactivate it instead");
        if (usage.inRelease(c.getId())) throw bad("It cannot be " + what + ": a dictionary release includes it"
                + "; deactivate it instead");
    }

    private boolean labelTaken(String label, String except) {
        return concepts.findAll().stream().anyMatch(c -> !c.getId().equals(except) && c.isActive()
                && c.getKind() == VocabularyConcept.Kind.SIDE_EFFECT && c.getLabel().equalsIgnoreCase(label));
    }

    private static String describe(VocabularyConcept c) {
        return c.getKind() == VocabularyConcept.Kind.RESPONSE ? "the response \"" + c.getLabel() + "\""
                : "the side effect \"" + c.getLabel() + "\"";
    }

    // ------------------------------------------------------------------ helpers

    private VocabularyPhrase savePhrase(VocabularyConcept c, String text, String username) {
        VocabularyPhrase p = new VocabularyPhrase();
        p.setConceptId(c.getId());
        p.setText(text);
        p.setType(VocabularyPhrase.Type.PHRASE);
        p.setSystem(false);
        p.setCreatedBy(username);
        p.setPosition(VocabularyPhrase.ADDED_POSITION_BASE);
        p = phrases.save(p);
        p.setPosition(VocabularyPhrase.ADDED_POSITION_BASE + p.getId().intValue());   // in the order they were added
        return phrases.save(p);
    }

    /** Keeps the concept dictionary's copy in step: added if missing, label, definition and status updated. */
    private void syncDictionary(VocabularyConcept c) {
        DictionaryConcept d = dictionaryConcepts.findById(c.getId()).orElseGet(() -> {
            DictionaryConcept n = new DictionaryConcept();
            n.setId(c.getId());
            n.setKind(DictionaryConcept.Kind.SIDE_EFFECT);
            return n;
        });
        d.setLabel(c.getLabel());
        d.setDefinition(c.getDefinition());
        d.setStatus(c.isActive() ? DictionaryConcept.Status.ACTIVE : DictionaryConcept.Status.DEPRECATED);
        dictionaryConcepts.save(d);
    }

    private VocabularyConcept concept(String id) {
        return concepts.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown concept " + id));
    }

    private VocabularyPhrase phrase(long id) {
        return phrases.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown phrase " + id));
    }

    private static String cleanLabel(String label) {
        String l = label == null ? "" : label.strip().replaceAll("\\s+", " ");
        if (l.length() < 3) throw bad("The label needs at least 3 characters");
        if (l.length() > 100) throw bad("The label can have at most 100 characters");
        if (l.toLowerCase(Locale.ROOT).startsWith("other")) throw bad("Labels starting with \"Other\" are reserved");
        return Character.toUpperCase(l.charAt(0)) + l.substring(1);
    }

    static String cleanPhrase(String text) {
        String t = text == null ? "" : text.strip().toLowerCase(Locale.ROOT).replaceAll("[\\s-]+", " ");
        if (t.length() > 100) throw bad("Phrases can have at most 100 characters");
        return t;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }

    private static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
