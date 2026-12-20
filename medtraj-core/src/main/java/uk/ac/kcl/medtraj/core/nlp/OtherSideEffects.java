package uk.ac.kcl.medtraj.core.nlp;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Side effects the vocabulary does not know, found only where the note explicitly labels them as such:
 * "one side effect (blood dyscrasia)", "side effects such as hair thinning", "adverse reaction: rash", "hair thinning
 * as a side effect". They are recorded as {@code Other: <words of the note>} ("Other: blood dyscrasia") and used like any
 * side effect. A descriptor that names a drug, is a known side effect (it gets that name), or says nothing ("these",
 * "none") is not one. The medSpaCy service finds the same phrases with the same patterns (OTHER findings), and LLM
 * extraction reports a side effect the vocabulary does not recognise the same way.
 */
public final class OtherSideEffects {

    private OtherSideEffects() {
    }

    public static final String PREFIX = "Other: ";

    private static final String LABEL = "(?:side|adverse)[ -]effects?|adverse (?:drug )?reactions?|\\bADRs?";
    private static final String WORDS = "[A-Za-z][A-Za-z'-]*(?:[ \\t]+[A-Za-z][A-Za-z'-]*){0,4}";
    /** "side effect (blood dyscrasia)" */
    private static final Pattern IN_BRACKETS = Pattern.compile("(?i)(?:" + LABEL + ")[ \\t]*\\([ \\t]*(" + WORDS + ")[ \\t]*\\)");
    /** "side effects such as hair thinning", "adverse reaction: rash" */
    private static final String STOP = "(?:and|or|but|which|that|were|was|is|are|has|have|had|noted|reported|discussed|experienced|on|with|from|in|at|since|after|while|due|for)\\b";
    private static final Pattern LISTED = Pattern.compile("(?i)(?:" + LABEL + ")[ \\t]*(?::|–|-|such as|including|e\\.g\\.?)[ \\t]+("
            + "(?!" + STOP + ")[A-Za-z][A-Za-z'-]*(?:[ \\t]+(?!" + STOP + ")[A-Za-z][A-Za-z'-]*){0,3}?)"
            + "(?=[ \\t]*(?:[,.;:)\\n]|" + STOP + "|$))");
    /** "hair thinning as a side effect", "dizziness, a known side effect" */
    private static final Pattern NAMED_AS = Pattern.compile("(?i)\\b(" + WORDS + ")(?:[ \\t]*,[ \\t]*an?|[ \\t]+as an?|[ \\t]+being an?)[ \\t]+"
            + "(?:(?:known|recognised|recognized|common|rare|possible|likely)[ \\t]+)?(?:side|adverse)[ -]effect");

    /** Words that are not part of an effect's name when they start the descriptor ("she developed rash as ..."). */
    private static final Set<String> LEADING = Set.of("she", "he", "they", "patient", "pt", "reported", "reports", "report",
            "developed", "develops", "experienced", "experiences", "experiencing", "had", "has", "have", "with", "of", "the",
            "a", "an", "some", "any", "also", "mild", "moderate", "severe", "significant", "which", "is", "was", "complained",
            "complains", "about", "noted", "notes", "described", "describes", "possible", "this", "that", "it", "one");
    /** Descriptors that name no effect. */
    private static final Set<String> EMPTY = Set.of("none", "nil", "no", "not", "any", "these", "those", "this", "that", "it",
            "them", "one", "some", "other", "others", "many", "several", "few", "all", "side effects", "side effect",
            "effects", "problems", "issues", "concerns", "symptoms", "medication", "the medication", "reported", "noted",
            "discussed", "known", "unknown", "listed", "above", "below");

    /**
     * The labelled side effects in [from, to) that the vocabulary does not already find there, as hits named
     * {@code Other: ...}. Descriptors overlapping a drug ({@code drugs}) are left out.
     */
    public static List<Hit<String>> find(String text, int from, int to, List<Span> drugs) {
        return find(text, from, to, drugs, ClinicalLexicons.SIDE_EFFECTS);
    }

    /** As {@link #find(String, int, int, List)}, with the given side-effect vocabulary. */
    public static List<Hit<String>> find(String text, int from, int to, List<Span> drugs, Lexicon<String> known) {
        List<Hit<String>> out = new ArrayList<>();
        for (Pattern p : List.of(IN_BRACKETS, LISTED, NAMED_AS)) {
            Matcher m = p.matcher(text).region(from, to);
            while (m.find()) {
                describe(text, m.start(1), m.end(1), drugs, known).ifPresent(h -> {
                    if (!h.value().startsWith(PREFIX)) return;                         // the vocabulary finds its own
                    if (out.stream().noneMatch(o -> o.span().overlaps(h.span()))) out.add(h);
                });
            }
        }
        return out;
    }

    /**
     * The side effect a labelled descriptor at [start, end) names, with leading words that are not part of its name
     * left out: its vocabulary name, or {@code Other: ...}. Empty when it names a drug ({@code drugs}) or no effect.
     */
    public static Optional<Hit<String>> describe(String text, int start, int end, List<Span> drugs) {
        return describe(text, start, end, drugs, ClinicalLexicons.SIDE_EFFECTS);
    }

    /** As {@link #describe(String, int, int, List)}, with the given side-effect vocabulary. */
    public static Optional<Hit<String>> describe(String text, int start, int end, List<Span> drugs, Lexicon<String> vocabulary) {
        Span d = trim(text, start, end);
        if (d == null || drugs.stream().anyMatch(x -> x.overlaps(d))) return Optional.empty();
        // a known side effect among the words is that one ("side effects such as weight gain")
        List<Hit<String>> known = vocabulary.findAll(text, d.start(), d.end());
        if (!known.isEmpty()) return Optional.of(known.get(0));
        String words = text.substring(d.start(), d.end());
        return name(words, vocabulary).map(n -> new Hit<>(n, d.start(), d.end(), words));
    }

    /**
     * What a side effect described in {@code words} is called: its vocabulary name if it is one, else
     * {@code Other: words}; empty when the words name no effect.
     */
    public static Optional<String> name(String words) {
        return name(words, ClinicalLexicons.SIDE_EFFECTS);
    }

    /** As {@link #name(String)}, with the given side-effect vocabulary. */
    public static Optional<String> name(String words, Lexicon<String> vocabulary) {
        if (words == null) return Optional.empty();
        String w = words.strip().replaceAll("[ \\t]+", " ");
        List<Hit<String>> known = vocabulary.findAll(w);
        if (!known.isEmpty() && known.get(0).end() - known.get(0).start() >= w.length() - 2) {
            return Optional.of(known.get(0).value());
        }
        String lower = w.toLowerCase(Locale.ROOT);
        String first = lower.split(" ")[0];
        if (lower.length() < 3 || EMPTY.contains(lower) || lower.matches(".*\\d.*")
                || Set.of("no", "not", "none", "nil", "nothing", "any", "without").contains(first)) {
            return Optional.empty();
        }
        return Optional.of(PREFIX + lower);
    }

    /** The descriptor without leading words that are not part of the effect's name. */
    private static Span trim(String text, int start, int end) {
        int s = start;
        while (s < end) {
            int e = s;
            while (e < end && !Character.isWhitespace(text.charAt(e))) e++;
            if (!LEADING.contains(text.substring(s, e).toLowerCase(Locale.ROOT))) break;
            s = e;
            while (s < end && Character.isWhitespace(text.charAt(s))) s++;
        }
        int e = end;
        while (e > s && (Character.isWhitespace(text.charAt(e - 1)) || text.charAt(e - 1) == '-')) e--;
        return e > s ? new Span(s, e) : null;
    }
}
