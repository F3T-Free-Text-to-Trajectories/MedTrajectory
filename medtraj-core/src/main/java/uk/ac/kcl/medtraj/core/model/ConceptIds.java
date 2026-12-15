package uk.ac.kcl.medtraj.core.model;

import uk.ac.kcl.medtraj.core.nlp.ClinicalLexicons;
import uk.ac.kcl.medtraj.core.nlp.Lexicon;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Stable concept-dictionary IDs for side effects and outcome values (see docs/CONCEPT-DICTIONARY.md). Medication
 * concepts keep their ontology slug. An ID is derived once from today's label or enum value and must never change:
 * {@code ConceptIdsTest} compares the derived IDs with a committed list, so renaming a lexicon label or an enum value
 * fails the build instead of silently orphaning a concept.
 */
public final class ConceptIds {

    /** The outcome value sets, with the enum each is generated from. */
    public enum ValueSet {
        RESPONSE("response", ResponseCategory.class, "Treatment response"),
        STOP_REASON("stop_reason", DiscontinuationReason.class, "Reason a medication was stopped"),
        AFTER_STOP("after_stop", AfterStopFinding.Kind.class, "What followed a stop");

        private final String id;
        private final Class<? extends Enum<?>> values;
        private final String title;

        ValueSet(String id, Class<? extends Enum<?>> values, String title) {
            this.id = id;
            this.values = values;
            this.title = title;
        }

        public String id() {
            return id;
        }

        public String title() {
            return title;
        }

        public List<? extends Enum<?>> members() {
            return List.of(values.getEnumConstants());
        }
    }

    /** One generated concept: kind, ID, display label and (for outcomes) its value set. */
    public record Generated(String kind, String id, String label, String valueSet) {
    }

    public static final String SIDE_EFFECT = "SIDE_EFFECT";
    public static final String OUTCOME = "OUTCOME";

    private ConceptIds() {
    }

    /** "Dizziness / hypotension" → "dizziness_hypotension"; "QTc prolongation" → "qtc_prolongation". */
    public static String sideEffect(String label) {
        return label.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_").replaceAll("(^_|_$)", "");
    }

    /** The side-effect concept for a stored side-effect name, or null for an "Other: …" finding or unknown label. */
    public static String sideEffectOrNull(String name) {
        if (name == null || name.isBlank() || name.startsWith("Other")) return null;
        return sideEffectLabels().contains(name) ? sideEffect(name) : null;
    }

    /** RESPONSE + PARTIAL → "response:partial". */
    public static String outcome(ValueSet set, Enum<?> value) {
        return set.id() + ":" + value.name().toLowerCase(Locale.ROOT);
    }

    /** SIDE_EFFECT_RESOLVED → "Side effect resolved". */
    public static String label(Enum<?> value) {
        String s = value.name().toLowerCase(Locale.ROOT).replace('_', ' ');
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    /** The side-effect labels in lexicon order, each once. */
    public static List<String> sideEffectLabels() {
        Set<String> labels = new LinkedHashSet<>();
        for (Lexicon.Entry<String> e : ClinicalLexicons.SIDE_EFFECTS.entries()) labels.add(e.value());
        return List.copyOf(labels);
    }

    /** Every side-effect and outcome concept the code defines, in a stable order. */
    public static List<Generated> generated() {
        List<Generated> out = new ArrayList<>();
        for (String label : sideEffectLabels()) out.add(new Generated(SIDE_EFFECT, sideEffect(label), label, null));
        for (ValueSet set : ValueSet.values()) {
            for (Enum<?> v : set.members()) out.add(new Generated(OUTCOME, outcome(set, v), label(v), set.id()));
        }
        return out;
    }
}
