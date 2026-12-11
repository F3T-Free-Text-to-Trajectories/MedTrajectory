package uk.ac.kcl.medtraj.core.nlp;

import uk.ac.kcl.medtraj.core.model.Certainty;
import uk.ac.kcl.medtraj.core.model.MedicationMention;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A medication history written as dated lines, as in a medication review or a summary of past admissions:
 * <pre>
 *   Current - clozapine 400mg, settled
 *   Oct 2016 - Aripiprazole 15mg mane and Lithium 600mg nocte
 *   Jan 2015 - June 2016 - Aripiprazole 15mg daily ...
 *   ADMISSION 2007 - Sodium Valproate MR 2g nocte
 * </pre>
 * A line that starts with a month and year, a year, or a range of them, followed by a dash or colon, recounts that
 * period. Its text runs on to the following lines until the next dated line, a line about the present ("Current",
 * "Plan", "Mental state", ...) or the end of the note. Read on their own, such lines look current (they rarely use
 * the past tense), and whether an extractor calls them current or historical depends on the extractor and the
 * wording. Mentions in them are therefore labelled {@link Certainty#HISTORICAL} at the note's own date, whatever the
 * extractor said, so that a recollected history never adds exposure: only notes written at the time and prescribing
 * records do. Negated, hypothetical and other labels are kept, and a line about the last month is left alone.
 * Lines with a full date (13/03/2016) are events in the note itself and are not treated as history.
 */
public final class MedicationHistory {

    /** A line counts as history only if its period began more than this many days before the note. */
    public static final int RECENT_DAYS = 30;

    private MedicationHistory() {
    }

    /** From {@code start} to {@code end} the note recounts the period beginning around {@code periodStart}. */
    public record Line(int start, int end, LocalDate periodStart) {
        public boolean covers(int s, int e) {
            return start <= s && e <= end;
        }
    }

    private static final String MONTH = "(?:jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*\\.?";
    private static final String PART = "(?:" + MONTH + "(?:\\s+(?:19|20)\\d{2})?|(?:19|20)\\d{2})";
    private static final String JOIN = "\\s*(?:-|–|—|to|until|and|&|/)\\s*";
    /** A dated line: optional bullet or "Admission"/"Since"/"From", the period, then a dash or colon. */
    private static final Pattern HEADER = Pattern.compile(
            "(?im)^[ \\t]*(?:[-*•·]\\s*)?(?:(?:admission|admitted|since|from|in)\\s+)?(" + PART + "(?:" + JOIN + PART
            + ")*)\\s*(?:-|–|—|:)(?=\\s)");
    /** A line about the present, which ends the history before it. */
    private static final Pattern PRESENT = Pattern.compile(
            "(?im)^[ \\t]*(?:current(?:ly)?|now|today|at present|presently|plan|impression|mental state|mse|risk"
            + "|on examination|seen today)\\b");
    private static final Pattern TOKEN = Pattern.compile("(?i)(" + MONTH + ")|((?:19|20)\\d{2})");

    /** The dated history lines of a note, in order. */
    public static List<Line> find(String text) {
        if (text == null || text.isEmpty()) return List.of();
        List<Integer> heads = new ArrayList<>();
        List<LocalDate> dates = new ArrayList<>();
        Matcher h = HEADER.matcher(text);
        while (h.find()) {
            LocalDate start = periodStart(h.group(1));
            if (start != null) {
                heads.add(h.start());
                dates.add(start);
            }
        }
        List<Integer> stops = new ArrayList<>();
        Matcher p = PRESENT.matcher(text);
        while (p.find()) stops.add(p.start());
        List<Line> out = new ArrayList<>();
        for (int i = 0; i < heads.size(); i++) {
            int s = heads.get(i);
            int end = i + 1 < heads.size() ? heads.get(i + 1) : text.length();
            for (int stop : stops) {
                if (stop > s && stop < end) {
                    end = stop;
                    break;
                }
            }
            out.add(new Line(s, end, dates.get(i)));
        }
        return out;
    }

    /**
     * The start of the period an extract opens with, when it is a dated history line ("July 2020 - Dec 2020 -
     * Haloperidol 2mg, partial response"). A mention's evidence is its line, so this tells which earlier course a
     * historical mention describes.
     */
    public static Optional<LocalDate> periodOf(String evidence) {
        List<Line> lines = find(evidence);
        if (lines.isEmpty() || !evidence.substring(0, lines.get(0).start()).isBlank()) return Optional.empty();
        return Optional.of(lines.get(0).periodStart());
    }

    /**
     * The mentions with those in a dated history line (of a period that began more than {@link #RECENT_DAYS} before
     * the note) labelled historical instead of current. Other labels, and mentions elsewhere, are unchanged.
     */
    public static List<MedicationMention> labelHistory(List<MedicationMention> mentions, String text, LocalDate noteDate) {
        if (mentions.isEmpty() || noteDate == null) return mentions;
        List<Line> history = find(text).stream()
                .filter(l -> ChronoUnit.DAYS.between(l.periodStart(), noteDate) > RECENT_DAYS).toList();
        if (history.isEmpty()) return mentions;
        List<MedicationMention> out = new ArrayList<>(mentions.size());
        for (MedicationMention m : mentions) {
            boolean inHistory = history.stream().anyMatch(l -> l.covers(m.start(), m.end()));
            if (inHistory && m.certainty() == Certainty.CURRENT) {
                MedicationMention.Builder b = m.toBuilder();
                b.certainty = Certainty.HISTORICAL;
                out.add(b.build());
            } else {
                out.add(m);
            }
        }
        return out;
    }

    /**
     * Roughly when the period a header names began: the 15th of its first month ("Dec - Jan 2017": 15 Dec 2016),
     * or 1 July of its first year when no month is given ("2014 - 2015": 1 July 2014). Null when no year is given.
     * Only used to tell a past period from the last month.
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
