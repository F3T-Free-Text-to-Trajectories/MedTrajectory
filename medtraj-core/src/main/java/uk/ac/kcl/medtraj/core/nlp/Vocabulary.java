package uk.ac.kcl.medtraj.core.nlp;

import uk.ac.kcl.medtraj.core.model.ResponseCategory;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * The side-effect and treatment-response vocabulary the extractors match: each value with its patterns.
 * {@link #BUILT_IN} is the one shipped in {@link ClinicalLexicons}; a deployment's vocabulary (kept in Postgres,
 * docs/EDITABLE-CONCEPTS.md) is built with {@link #of}. The lexicons are compiled once, when the vocabulary is built.
 *
 * @param version where the vocabulary came from: {@code built-in}, or the deployment's vocabulary version
 */
public record Vocabulary(String version, Lexicon<String> sideEffects, Lexicon<ResponseCategory> responses) {

    public static final String BUILT_IN_VERSION = "built-in";

    public static final Vocabulary BUILT_IN =
            new Vocabulary(BUILT_IN_VERSION, ClinicalLexicons.SIDE_EFFECTS, ClinicalLexicons.RESPONSES);

    /** One value and one regular expression that finds it, as {@link Lexicon} takes them. */
    public record Term(String value, String regex) {
    }

    /** A vocabulary from terms, in the order given (on equal-length overlaps the earlier term wins). */
    public static Vocabulary of(String version, List<Term> sideEffects, List<Term> responses) {
        Lexicon<String> se = new Lexicon<>();
        for (Term t : sideEffects) se.add(t.value(), t.regex());
        Lexicon<ResponseCategory> rs = new Lexicon<>();
        for (Term t : responses) rs.add(ResponseCategory.valueOf(t.value()), t.regex());
        return new Vocabulary(version, se, rs);
    }

    /** The built-in terms, in {@link ClinicalLexicons} order: the seed of a deployment's vocabulary. */
    public static List<Term> builtInSideEffects() {
        return ClinicalLexicons.SIDE_EFFECTS.entries().stream().map(e -> new Term(e.value(), e.regex())).toList();
    }

    public static List<Term> builtInResponses() {
        return ClinicalLexicons.RESPONSES.entries().stream().map(e -> new Term(e.value().name(), e.regex())).toList();
    }

    /**
     * The pattern for a plain phrase an administrator types: matched literally, case-insensitively, with any run of
     * spaces or hyphens between words, and an optional plural "s" on the last word.
     */
    public static String phraseRegex(String phrase) {
        String[] words = phrase.strip().toLowerCase(Locale.ROOT).split("[\\s-]+");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < words.length; i++) {
            if (i > 0) sb.append("[\\s-]+");
            sb.append(Pattern.quote(words[i]));
        }
        return sb.append("s?").toString();
    }
}
