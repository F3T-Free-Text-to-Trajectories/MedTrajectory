package uk.ac.kcl.medtraj.core.nlp;

import uk.ac.kcl.medtraj.core.model.OntologyConcept;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Dictionary matcher for ontology concepts (names, brand names and synonyms).
 * Built once per ontology scope and safe to share between threads.
 */
public final class ConceptMatcher {

    public record ConceptHit(OntologyConcept concept, int start, int end, String text) {
        public Span span() {
            return new Span(start, end);
        }
    }

    private final Map<String, OntologyConcept> byTerm = new HashMap<>();
    private final Map<String, OntologyConcept> byId = new LinkedHashMap<>();
    private final Pattern pattern;

    public ConceptMatcher(Collection<OntologyConcept> concepts) {
        List<String> terms = new ArrayList<>();
        for (OntologyConcept c : concepts) {
            byId.put(c.id(), c);
            addTerm(terms, c.name(), c);
            addTerm(terms, c.id(), c);
            for (String s : c.synonyms()) addTerm(terms, s, c);
        }
        // Longest first so that "risperidone long acting injection" beats "risperidone".
        terms.sort(Comparator.comparingInt(String::length).reversed());
        if (terms.isEmpty()) {
            pattern = null;
        } else {
            StringBuilder sb = new StringBuilder("(?<![\\p{L}\\p{N}])(?:");
            for (int i = 0; i < terms.size(); i++) {
                if (i > 0) sb.append('|');
                sb.append(termRegex(terms.get(i)));
            }
            sb.append(")(?![\\p{L}\\p{N}])");
            pattern = Pattern.compile(sb.toString(), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
        }
    }

    private void addTerm(List<String> terms, String term, OntologyConcept c) {
        if (term == null) return;
        String norm = normalise(term);
        if (norm.length() < 3) return; // avoid matching noise such as "AP"
        if (byTerm.putIfAbsent(norm, c) == null) terms.add(norm);
    }

    /** Whitespace and hyphen tolerant regex for a dictionary term. */
    private static String termRegex(String term) {
        String[] parts = term.split("[\\s\\-]+");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) sb.append("[\\s\\-]+");
            sb.append(Pattern.quote(parts[i]));
        }
        return sb.toString();
    }

    static String normalise(String s) {
        return s.trim().toLowerCase(Locale.ROOT).replaceAll("[\\s\\-]+", " ");
    }

    public List<ConceptHit> find(String text) {
        return find(text, 0, text.length());
    }

    public List<ConceptHit> find(String text, int from, int to) {
        List<ConceptHit> hits = new ArrayList<>();
        if (pattern == null) return hits;
        Matcher m = pattern.matcher(text);
        m.region(from, to);
        m.useTransparentBounds(true);
        while (m.find()) {
            OntologyConcept c = byTerm.get(normalise(m.group()));
            if (c != null) hits.add(new ConceptHit(c, m.start(), m.end(), m.group()));
        }
        return hits;
    }

    /**
     * Normalise a structured medication string such as "Olanzapine 10mg tablets" to a concept.
     * Tries an exact term match first, then the first dictionary hit inside the string.
     */
    public Optional<OntologyConcept> normaliseDrug(String raw) {
        if (raw == null || raw.isBlank()) return Optional.empty();
        OntologyConcept exact = byTerm.get(normalise(raw));
        if (exact != null) return Optional.of(exact);
        List<ConceptHit> hits = find(raw);
        return hits.isEmpty() ? Optional.empty() : Optional.of(hits.get(0).concept());
    }

    public Optional<OntologyConcept> byId(String id) {
        return Optional.ofNullable(byId.get(id));
    }

    public Collection<OntologyConcept> concepts() {
        return byId.values();
    }

    public boolean isEmpty() {
        return byId.isEmpty();
    }
}
