package uk.ac.kcl.medtraj.core.nlp;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Sentence segmentation tuned for clinical notes (line-based lists, abbreviations, decimals). */
public final class TextSegmenter {

    private static final Set<String> ABBREVIATIONS = Set.of(
            "dr", "mr", "mrs", "ms", "e.g", "i.e", "eg", "ie", "etc", "vs", "approx", "st", "no", "nos",
            "inc", "ref", "tab", "tabs", "cap", "caps", "max", "min", "prof", "dept", "wk", "wks");

    private TextSegmenter() {
    }

    /** Sentence spans, trimmed of surrounding whitespace; empty sentences are dropped. */
    public static List<Span> sentences(String text) {
        List<Span> out = new ArrayList<>();
        int start = 0;
        int n = text.length();
        for (int i = 0; i < n; i++) {
            char c = text.charAt(i);
            boolean boundary = false;
            int cut = i + 1;
            if (c == '\n' || c == '\r') {
                boundary = true;
                cut = i;
            } else if ((c == '.' || c == '!' || c == '?') && isSentenceEnd(text, i)) {
                boundary = true;
            }
            if (boundary) {
                addTrimmed(text, start, cut, out);
                start = i + 1;
            }
        }
        addTrimmed(text, start, n, out);
        return out;
    }

    private static boolean isSentenceEnd(String text, int i) {
        int n = text.length();
        if (i + 1 >= n) return true;
        if (!Character.isWhitespace(text.charAt(i + 1))) return false; // 2.5mg, e.g.x
        int j = i + 1;
        while (j < n && (text.charAt(j) == ' ' || text.charAt(j) == '\t')) j++;
        if (j >= n) return true;
        char next = text.charAt(j);
        if (next == '\n' || next == '\r') return true;
        if (!(Character.isUpperCase(next) || Character.isDigit(next) || next == '"' || next == '\''
                || next == '-' || next == '*' || next == '(')) {
            return false;
        }
        if (text.charAt(i) != '.') return true;
        // Check the token before the period against known abbreviations.
        int k = i - 1;
        while (k >= 0 && !Character.isWhitespace(text.charAt(k)) && text.charAt(k) != '(') k--;
        String token = text.substring(k + 1, i).toLowerCase(Locale.ROOT);
        if (token.length() == 1 && Character.isLetter(token.charAt(0))) return false; // initials
        return !ABBREVIATIONS.contains(token);
    }

    private static void addTrimmed(String text, int s, int e, List<Span> out) {
        while (s < e && Character.isWhitespace(text.charAt(s))) s++;
        while (e > s && Character.isWhitespace(text.charAt(e - 1))) e--;
        if (e > s) out.add(new Span(s, e));
    }

    /** True when a blank line separates two positions (a paragraph break). */
    public static boolean paragraphBreakBetween(String text, int from, int to) {
        if (from >= to) return false;
        String between = text.substring(Math.max(0, from), Math.min(text.length(), to));
        return between.contains("\n\n") || between.contains("\r\n\r\n");
    }
}
