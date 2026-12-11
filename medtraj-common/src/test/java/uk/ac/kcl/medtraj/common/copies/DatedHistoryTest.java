package uk.ac.kcl.medtraj.common.copies;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class DatedHistoryTest {

    /** Synthetic medication review laid out as dated lines, newest first. */
    static final String REVIEW = String.join("\n",
            "Medication review",
            "",
            "Current - clozapine titration, tolerating well, settled on the ward.",
            "",
            "Feb & March 2017 - Zuclopenthixol depot 200mg fortnightly, little response. Promethazine PRN.",
            "",
            "Dec - Jan 2017 - Olanzapine (poor adherence), sodium valproate, limited response.",
            "",
            "Oct 2016 - Aripiprazole 15mg mane and lithium 600mg nocte",
            "ADMISSION - admitted from the general hospital with dehydration; lithium held.",
            "",
            "Jan 2015 - June 2016 - Aripiprazole 15mg daily, lithium 400mg nocte",
            "",
            "2013 - Aripiprazole 5mg, lithium 600mg",
            "",
            "March 2009 to May 2009 - discharged on quetiapine 150mg nocte",
            "",
            "ADMISSION 2007 - Sodium valproate 2g nocte",
            "",
            "Plan: continue clozapine, bloods weekly.");

    private static String at(String text, EmbeddedDocuments.Segment s) {
        return text.substring(s.start(), s.end()).trim();
    }

    @Test
    void eachDatedLineIsDatedToTheMiddleOfItsFirstMonth() {
        List<EmbeddedDocuments.Segment> segs = DatedHistory.find(REVIEW);
        assertThat(segs).extracting(EmbeddedDocuments.Segment::date).containsExactly(
                LocalDate.of(2017, 2, 15), LocalDate.of(2016, 12, 15), LocalDate.of(2016, 10, 15),
                LocalDate.of(2015, 1, 15), LocalDate.of(2013, 7, 1), LocalDate.of(2009, 3, 15), LocalDate.of(2007, 7, 1));
        assertThat(at(REVIEW, segs.get(0))).startsWith("Feb & March 2017").contains("Promethazine");
        // the undated admission paragraph under "Oct 2016" belongs to that period
        assertThat(at(REVIEW, segs.get(2))).contains("lithium held");
        // the plan is about now: the last history line stops before it
        assertThat(at(REVIEW, segs.get(6))).doesNotContain("Plan");
    }

    @Test
    void theCurrentLineIsNotPartOfTheHistory() {
        int current = REVIEW.indexOf("clozapine titration");
        assertThat(DatedHistory.find(REVIEW)).noneMatch(s -> s.covers(current, current + 9));
    }

    @Test
    void mentionsInOlderLinesAreReDatedAndRecentOnesAreNot() {
        var a = new CopyDetector.Analysis(List.of(), DatedHistory.find(REVIEW), LocalDate.of(2017, 4, 20), 30);
        int olz = REVIEW.indexOf("Olanzapine"), cloz = REVIEW.indexOf("clozapine titration");
        assertThat(a.originOf(olz, olz + 10)).isEqualTo(new CopyOrigin(null, LocalDate.of(2016, 12, 15)));
        assertThat(a.originOf(cloz, cloz + 9)).isNull();
        var sameMonth = new CopyDetector.Analysis(List.of(), DatedHistory.find(REVIEW), LocalDate.of(2017, 3, 1), 30);
        int zuc = REVIEW.indexOf("Zuclopenthixol");
        assertThat(sameMonth.originOf(zuc, zuc + 14)).isNull();     // within the copy-forward window: counts as now
    }

    @Test
    void ordinaryNotesAreLeftAlone() {
        assertThat(DatedHistory.find("Seen today. Started olanzapine 5mg nocte.\nReview in 2 weeks - sooner if needed.")).isEmpty();
        assertThat(DatedHistory.find("13/03/2016 - started olanzapine")).isEmpty();     // a full date: an event, not a period
        assertThat(DatedHistory.find("May need to - consider depot")).isEmpty();
        assertThat(DatedHistory.find("Olanzapine 10mg - 2 tablets")).isEmpty();
    }

    @Test
    void periodStarts() {
        assertThat(DatedHistory.periodStart("Nov 2009 – Jan 2010")).isEqualTo(LocalDate.of(2009, 11, 15));
        assertThat(DatedHistory.periodStart("Nov & Dec 2016")).isEqualTo(LocalDate.of(2016, 11, 15));
        assertThat(DatedHistory.periodStart("2014 - 2015")).isEqualTo(LocalDate.of(2014, 7, 1));
        assertThat(DatedHistory.periodStart("Sept")).isNull();
    }
}
