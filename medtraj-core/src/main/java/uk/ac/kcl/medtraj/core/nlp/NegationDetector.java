package uk.ac.kcl.medtraj.core.nlp;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A compact NegEx-style negation detector. A finding is negated when a negation trigger
 * occurs within {@value #MAX_TOKENS_BEFORE} tokens before it (without a scope terminator in
 * between) or a post-negation trigger follows it closely ("tremor has resolved").
 */
public final class NegationDetector {

    static final int MAX_TOKENS_BEFORE = 6;
    private static final int MAX_TOKENS_AFTER = 3;

    private static final Pattern PRE = Pattern.compile(
            "(?<![\\p{L}])(no|not|nil|denies|denied|denying|without|never|absence of|free of|negative for|"
                    + "no evidence of|no signs? of|no reports? of|no complaints? of|did not report|does not report|"
                    + "no longer (?:has|having|experiencing|reports?)|resolution of)(?![\\p{L}])",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern POST = Pattern.compile(
            "^\\W{0,3}(?:\\w+\\W+){0," + MAX_TOKENS_AFTER + "}?(has resolved|have resolved|resolved|"
                    + "not present|absent|ruled out|denied|settled)(?![\\p{L}])",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern TERMINATOR = Pattern.compile(
            "(?<![\\p{L}])(but|however|although|though|apart from|except|aside from|whereas)(?![\\p{L}])|[;:.]",
            Pattern.CASE_INSENSITIVE);

    private NegationDetector() {
    }

    /**
     * @param text     full document text
     * @param scope    the sentence containing the finding
     * @param finding  the finding span
     */
    public static boolean isNegated(String text, Span scope, Span finding) {
        String before = text.substring(scope.start(), finding.start());
        // Cut the window at the last scope terminator.
        Matcher t = TERMINATOR.matcher(before);
        int windowStart = 0;
        while (t.find()) windowStart = t.end();
        String window = before.substring(windowStart);
        Matcher m = PRE.matcher(window);
        int lastEnd = -1;
        while (m.find()) lastEnd = m.end();
        if (lastEnd >= 0) {
            String gap = window.substring(lastEnd).trim();
            int tokens = gap.isEmpty() ? 0 : gap.split("\\s+").length;
            if (tokens <= MAX_TOKENS_BEFORE) return true;
        }
        String after = text.substring(finding.end(), scope.end());
        Matcher tAfter = TERMINATOR.matcher(after);
        if (tAfter.find()) after = after.substring(0, tAfter.start());
        return POST.matcher(after).find();
    }

    /** Convenience for tests. */
    static boolean anyNegated(String sentence, List<String> findings) {
        Span scope = new Span(0, sentence.length());
        for (String f : findings) {
            int i = sentence.toLowerCase().indexOf(f.toLowerCase());
            if (i >= 0 && isNegated(sentence, scope, new Span(i, i + f.length()))) return true;
        }
        return false;
    }
}
