package uk.ac.kcl.medtraj.common.copies;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds text one note shares with another. Words are compared case-insensitively, ignoring punctuation and spacing,
 * as overlapping sequences of {@link #K} words ("shingles"). For the index, each note keeps a sample of its shingle
 * hashes chosen by winnowing (the smallest hash in every window of {@link #W}); any stretch of at least K + W - 1
 * shared words is guaranteed to share at least one of them, so the index finds every candidate worth aligning.
 */
public final class TextFingerprints {

    /** Words per shingle. */
    public static final int K = 8;
    /** Winnowing window: one fingerprint per W shingles at least. */
    public static final int W = 8;

    private static final Pattern WORD = Pattern.compile("[A-Za-z0-9]+");

    private TextFingerprints() {
    }

    /** A word and where it is in the text. */
    public record Token(String word, int start, int end) {
    }

    /** A stretch of text, in characters, and its length in words. */
    public record Span(int start, int end, int words) {
        public boolean covers(int s, int e) {
            return start <= s && e <= end;
        }
    }

    public static List<Token> tokens(String text) {
        List<Token> out = new ArrayList<>();
        if (text == null) return out;
        Matcher m = WORD.matcher(text);
        while (m.find()) out.add(new Token(m.group().toLowerCase(java.util.Locale.ROOT), m.start(), m.end()));
        return out;
    }

    /** 48-bit hash of each run of K words (FNV-1a), one per starting word. */
    public static long[] shingles(List<Token> tokens) {
        int n = Math.max(0, tokens.size() - K + 1);
        long[] out = new long[n];
        for (int i = 0; i < n; i++) {
            long h = 0xcbf29ce484222325L;
            for (int j = i; j < i + K; j++) {
                String w = tokens.get(j).word();
                for (int c = 0; c < w.length(); c++) {
                    h ^= w.charAt(c);
                    h *= 0x100000001b3L;
                }
                h ^= ' ';
                h *= 0x100000001b3L;
            }
            out[i] = h & 0xFFFFFFFFFFFFL;
        }
        return out;
    }

    /** The winnowed sample of shingle hashes stored with a note (hex strings, at most {@code max}, evenly spread). */
    public static List<String> fingerprints(String text, int max) {
        long[] sh = shingles(tokens(text));
        Set<Long> picked = new LinkedHashSet<>();
        if (sh.length == 0) return List.of();
        if (sh.length <= W) {
            long min = Long.MAX_VALUE;
            for (long h : sh) min = Math.min(min, h);
            picked.add(min);
        } else {
            for (int i = 0; i + W <= sh.length; i++) {
                long min = Long.MAX_VALUE;
                for (int j = i; j < i + W; j++) min = Math.min(min, sh[j]);
                picked.add(min);
            }
        }
        List<String> all = new ArrayList<>(picked.size());
        for (long h : picked) all.add(Long.toHexString(h));
        if (max <= 0 || all.size() <= max) return all;
        List<String> out = new ArrayList<>(max);
        for (int i = 0; i < max; i++) out.add(all.get((int) ((long) i * all.size() / max)));
        return out;
    }

    /**
     * Stretches of {@code text} that also occur in {@code other}, of at least {@code minWords} words. A word or two
     * changed inside a copied passage (a gap of up to K shingles) does not split it.
     */
    public static List<Span> shared(String text, String other, int minWords) {
        List<Token> a = tokens(text);
        long[] sa = shingles(a);
        long[] sb = shingles(tokens(other));
        List<Span> out = new ArrayList<>();
        if (sa.length == 0 || sb.length == 0) return out;
        Set<Long> inOther = new HashSet<>(sb.length * 2);
        for (long h : sb) inOther.add(h);
        int runStart = -1, runEnd = -1;          // shingle indexes of the current run
        for (int i = 0; i <= sa.length; i++) {
            boolean match = i < sa.length && inOther.contains(sa[i]);
            if (match) {
                if (runStart >= 0 && i - runEnd > K) {           // too long a gap: close the run
                    add(out, a, runStart, runEnd, minWords);
                    runStart = -1;
                }
                if (runStart < 0) runStart = i;
                runEnd = i;
            }
        }
        if (runStart >= 0) add(out, a, runStart, runEnd, minWords);
        return out;
    }

    private static void add(List<Span> out, List<Token> a, int firstShingle, int lastShingle, int minWords) {
        int firstWord = firstShingle, lastWord = lastShingle + K - 1;
        int words = lastWord - firstWord + 1;
        if (words >= minWords) out.add(new Span(a.get(firstWord).start(), a.get(lastWord).end(), words));
    }
}
