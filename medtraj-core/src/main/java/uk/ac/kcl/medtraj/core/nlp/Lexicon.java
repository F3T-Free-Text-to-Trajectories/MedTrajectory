package uk.ac.kcl.medtraj.core.nlp;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * An ordered set of regular-expression cues mapping surface text to a category value.
 * Patterns are case-insensitive and anchored to word boundaries. When matches overlap,
 * the longer match wins, so "no improvement" beats "improvement" and "non-adherent"
 * beats "adherent"; on equal length the cue declared first wins.
 */
public final class Lexicon<T> {

    private record Cue<T>(T value, String regex, Pattern pattern, int priority) {
    }

    /** One value and one of its patterns, as written (without the word-boundary wrapper). */
    public record Entry<T>(T value, String regex) {
    }

    private final List<Cue<T>> cues = new ArrayList<>();

    public Lexicon<T> add(T value, String... regexes) {
        for (String regex : regexes) {
            Pattern p = Pattern.compile("(?<![\\p{L}\\p{N}])(?:" + regex + ")(?![\\p{L}\\p{N}])",
                    Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
            cues.add(new Cue<>(value, regex, p, cues.size()));
        }
        return this;
    }

    public List<Hit<T>> findAll(String text) {
        return findAll(text, 0, text.length());
    }

    /** All non-overlapping hits inside [from, to), sorted by position. */
    public List<Hit<T>> findAll(String text, int from, int to) {
        record Raw<T>(Hit<T> hit, int priority) {
        }
        List<Raw<T>> raw = new ArrayList<>();
        for (Cue<T> cue : cues) {
            Matcher m = cue.pattern.matcher(text);
            m.region(from, to);
            m.useTransparentBounds(true);
            while (m.find()) {
                raw.add(new Raw<>(new Hit<>(cue.value, m.start(), m.end(), m.group()), cue.priority));
            }
        }
        raw.sort(Comparator.<Raw<T>>comparingInt(r -> -(r.hit.end() - r.hit.start()))
                .thenComparingInt(Raw::priority));
        List<Hit<T>> accepted = new ArrayList<>();
        outer:
        for (Raw<T> r : raw) {
            for (Hit<T> a : accepted) {
                if (a.span().overlaps(r.hit.span())) continue outer;
            }
            accepted.add(r.hit);
        }
        accepted.sort(Comparator.comparingInt(Hit::start));
        return accepted;
    }

    /** The cues in declaration order, e.g. to share the vocabulary with another matcher. */
    public List<Entry<T>> entries() {
        return cues.stream().map(c -> new Entry<>(c.value(), c.regex())).toList();
    }

    public boolean matchesAny(String text) {
        return !findAll(text).isEmpty();
    }
}
