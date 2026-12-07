package uk.ac.kcl.medtraj.common.copies;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Older documents pasted into a note, recognised by the header that introduces them: a forwarded or replied email
 * ("-----Original Message-----", a From / Sent block), or a letter's "Dictated:", "Typed:", "Date of letter:",
 * "Letter dated …" or "copy of (the) letter / note / report / summary dated …". Deliberately narrow: fields such as
 * "Date of admission" are part of the note itself and are not treated as the start of another document.
 * Used when the original was never uploaded on its own, so it cannot be found as copied text.
 */
public final class EmbeddedDocuments {

    private EmbeddedDocuments() {
    }

    /** From {@code start} to {@code end} the text is a document written on {@code date}. */
    public record Segment(int start, int end, LocalDate date) {
        public boolean covers(int s, int e) {
            return start <= s && e <= end;
        }
    }

    private static final String DATE =
            "(\\d{1,2}[/.\\-]\\d{1,2}[/.\\-]\\d{2,4}"
            + "|\\d{1,2}(?:st|nd|rd|th)?\\s+(?:Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Sept|Oct|Nov|Dec)[a-z]*\\.?,?\\s+\\d{4}"
            + "|(?:Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Sept|Oct|Nov|Dec)[a-z]*\\.?\\s+\\d{1,2}(?:st|nd|rd|th)?,?\\s+\\d{4})";

    private static final Pattern EMAIL = Pattern.compile(
            "(?im)^[ \\t>]*(?:-{2,}\\s*(?:original message|forwarded message)\\s*-{2,}|from:[^\\n]*\\n(?:[ \\t>]*[^\\n]*\\n){0,3}?[ \\t>]*(?:sent|date):)");
    private static final Pattern EMAIL_DATE = Pattern.compile("(?i)(?:sent|date)\\s*:\\s*(?:[A-Za-z]+,?\\s+)?" + DATE);
    private static final Pattern LETTER = Pattern.compile(
            "(?im)(?:^[ \\t]*(?:dictated|typed|date dictated|date typed|date of letter|letter date)(?:\\s+on)?\\s*:?\\s*" + DATE
            + "|\\b(?:letter|note|report|summary|correspondence)\\s+dated\\s+" + DATE + ")");

    /** The dated embedded documents in a note, in order; each runs until the next one starts or the note ends. */
    public static List<Segment> find(String text) {
        List<int[]> starts = new ArrayList<>();      // {headerStart}
        List<LocalDate> dates = new ArrayList<>();
        if (text == null || text.isEmpty()) return List.of();
        Matcher e = EMAIL.matcher(text);
        int lastEmail = -1000;
        LocalDate lastEmailDate = null;
        while (e.find()) {
            Matcher d = EMAIL_DATE.matcher(text.substring(e.start(), Math.min(text.length(), e.start() + 600)));
            LocalDate date = d.find() ? parse(d.group(1)) : null;
            // "-----Original Message-----" and the From / Sent block under it are one header
            if (date != null && !(e.start() - lastEmail < 300 && date.equals(lastEmailDate))) {
                starts.add(new int[]{e.start()});
                dates.add(date);
                lastEmail = e.start();
                lastEmailDate = date;
            }
        }
        Matcher l = LETTER.matcher(text);
        while (l.find()) {
            String g = l.group(1) != null ? l.group(1) : l.group(2);
            LocalDate date = parse(g);
            if (date != null) {
                int lineStart = text.lastIndexOf('\n', l.start()) + 1;
                starts.add(new int[]{lineStart});
                dates.add(date);
            }
        }
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < starts.size(); i++) order.add(i);
        order.sort((x, y) -> Integer.compare(starts.get(x)[0], starts.get(y)[0]));
        List<Segment> out = new ArrayList<>();
        for (int k = 0; k < order.size(); k++) {
            int i = order.get(k);
            int s = starts.get(i)[0];
            if (!out.isEmpty() && out.get(out.size() - 1).start() == s) continue;    // two headers on one line
            int end = text.length();
            for (int m = k + 1; m < order.size(); m++) {
                if (starts.get(order.get(m))[0] > s) {
                    end = starts.get(order.get(m))[0];
                    break;
                }
            }
            out.add(new Segment(s, end, dates.get(i)));
        }
        return out;
    }

    private static final List<DateTimeFormatter> WORDS = List.of(
            fmt("d MMMM uuuu"), fmt("d MMM uuuu"), fmt("MMMM d uuuu"), fmt("MMM d uuuu"));
    private static final Pattern NUMERIC = Pattern.compile("(\\d{1,2})[/.\\-](\\d{1,2})[/.\\-](\\d{2,4})");

    private static DateTimeFormatter fmt(String p) {
        return new DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern(p).toFormatter(Locale.UK);
    }

    /** dd/mm/yyyy (or with - or .; two-digit years: 00-30 are 2000s, the rest 1900s) or a date written in words. */
    static LocalDate parse(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        try {
            Matcher n = NUMERIC.matcher(s);
            LocalDate d;
            if (n.matches()) {
                int y = Integer.parseInt(n.group(3));
                if (n.group(3).length() == 2) y += y <= 30 ? 2000 : 1900;
                d = LocalDate.of(y, Integer.parseInt(n.group(2)), Integer.parseInt(n.group(1)));
            } else {
                String w = s.replaceAll("(?i)(\\d)(st|nd|rd|th)", "$1").replace(",", " ").replace(".", " ")
                        .replaceAll("(?i)\\bsept\\b", "Sep").replaceAll("\\s+", " ").trim();
                d = null;
                for (DateTimeFormatter f : WORDS) {
                    try {
                        d = LocalDate.parse(w, f);
                        break;
                    } catch (DateTimeParseException ignored) {
                        // try the next format
                    }
                }
            }
            return d != null && d.getYear() >= 1950 && d.getYear() <= 2100 ? d : null;
        } catch (java.time.DateTimeException | NumberFormatException e) {
            return null;
        }
    }
}
