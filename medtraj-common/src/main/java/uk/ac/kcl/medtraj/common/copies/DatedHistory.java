package uk.ac.kcl.medtraj.common.copies;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A medication history written as dated lines, as in a medication review or a summary of past admissions:
 * <pre>
 *   Oct 2016 - Aripiprazole 15mg mane and Lithium 600mg nocte
 *   Jan 2015 - June 2016 - Aripiprazole 15mg daily ...
 *   ADMISSION 2007 - Sodium Valproate MR 2g nocte
 * </pre>
 * A line that starts with a month and year, a year, or a range of them, followed by a dash or colon, describes that
 * period, not the day the note was written. Its text runs on to the following lines until the next dated line, a line
 * about the present ("Current", "Plan", "Mental state", ...) or the end of the note, and is dated to the middle of the
 * period's first month (the 15th), or to 1 July when only a year is given: the day is unknown, and the middle halves
 * the largest possible error. Lines with a full date (13/03/2016) are left alone: they are usually events in the note itself.
 */
public final class DatedHistory {

    private DatedHistory() {
    }

    private static final String MONTH = "(?:jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*\\.?";
    private static final String PART = "(?:" + MONTH + "(?:\\s+(?:19|20)\\d{2})?|(?:19|20)\\d{2})";
    private static final String JOIN = "\\s*(?:-|–|—|to|until|and|&|/)\\s*";
    /** A dated line: optional bullet or "Admission"/"Since"/"From", the period, then a dash or colon. */
    private static final Pattern HEADER = Pattern.compile(
            "(?im)^[ \\t]*(?:[-*•·]\\s*)?(?:(?:admission|admitted|since|from|in)\\s+)?(" + PART + "(?:" + JOIN + PART + ")*)\\s*(?:-|–|—|:)(?=\\s)");
    /** A line about the present, which ends the history before it. */
    private static final Pattern PRESENT = Pattern.compile(
            "(?im)^[ \\t]*(?:current(?:ly)?|now|today|at present|presently|plan|impression|mental state|mse|risk|on examination|seen today)\\b");
    private static final Pattern TOKEN = Pattern.compile("(?i)(" + MONTH + ")|((?:19|20)\\d{2})");

    /** The dated history lines in a note, in order, each with the start of the period it describes. */
    public static List<EmbeddedDocuments.Segment> find(String text) {
        if (text == null || text.isEmpty()) return List.of();
        List<int[]> heads = new ArrayList<>();
        List<LocalDate> dates = new ArrayList<>();
        Matcher h = HEADER.matcher(text);
        while (h.find()) {
            LocalDate start = periodStart(h.group(1));
            if (start != null) {
                heads.add(new int[]{h.start()});
                dates.add(start);
            }
        }
        List<Integer> stops = new ArrayList<>();
        Matcher p = PRESENT.matcher(text);
        while (p.find()) stops.add(p.start());
        List<EmbeddedDocuments.Segment> out = new ArrayList<>();
        for (int i = 0; i < heads.size(); i++) {
            int s = heads.get(i)[0];
            int end = i + 1 < heads.size() ? heads.get(i + 1)[0] : text.length();
            for (int stop : stops) {
                if (stop > s && stop < end) {
                    end = stop;
                    break;
                }
            }
            out.add(new EmbeddedDocuments.Segment(s, end, dates.get(i)));
        }
        return out;
    }

    /**
     * When the period a header names began: the 15th of its first month ("Dec - Jan 2017": 15 Dec 2016,
     * "Feb & March 2017": 15 Feb 2017), or 1 July of its first year when no month is given ("2014 - 2015": 1 July 2014).
     * Null when no year is given.
     */
    static LocalDate periodStart(String header) {
        List<Integer> months = new ArrayList<>();
        List<Integer> years = new ArrayList<>();
        Matcher t = TOKEN.matcher(header);
        Integer pending = null;
        while (t.find()) {
            if (t.group(1) != null) {
                if (pending != null) {       // a month without its own year, e.g. "Dec" in "Dec - Jan 2017"
                    months.add(pending);
                    years.add(null);
                }
                pending = month(t.group(1));
            } else {
                months.add(pending);
                years.add(Integer.parseInt(t.group(2)));
                pending = null;
            }
        }
        if (pending != null) {
            months.add(pending);
            years.add(null);
        }
        if (years.stream().allMatch(y -> y == null)) return null;
        // a part without a year takes the next part's year, or the year before when its month comes later in the year
        for (int i = years.size() - 1; i >= 0; i--) {
            if (years.get(i) != null) continue;
            Integer nextYear = null, nextMonth = null;
            for (int j = i + 1; j < years.size(); j++) {
                if (years.get(j) != null) {
                    nextYear = years.get(j);
                    nextMonth = months.get(j);
                    break;
                }
            }
            if (nextYear == null) return null;
            Integer m = months.get(i);
            years.set(i, m != null && nextMonth != null && m > nextMonth ? nextYear - 1 : nextYear);
        }
        int year = years.get(0);
        Integer month = months.get(0);
        if (year < 1950 || year > 2100) return null;
        return month == null ? LocalDate.of(year, 7, 1) : LocalDate.of(year, month, 15);
    }

    private static Integer month(String word) {
        String w = word.toLowerCase(Locale.ROOT);
        String[] names = {"jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec"};
        for (int i = 0; i < names.length; i++) if (w.startsWith(names[i])) return i + 1;
        return null;
    }
}
