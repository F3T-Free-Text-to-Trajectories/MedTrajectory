package uk.ac.kcl.medtraj.common.copies;

import org.junit.jupiter.api.Test;
import uk.ac.kcl.medtraj.common.search.DocumentStore;
import uk.ac.kcl.medtraj.common.search.NoteDocument;

import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The sample dataset's correspondence examples come out as documented: a pasted clinic letter is attributed to the
 * letter, its amended copy a few days later counts as fresh, and the forwarded email is placed at its own date.
 * The index lookup is stood in for by comparing fingerprints with every note of the patient.
 */
class SampleDataCopiesTest {

    record Note(String id, String patient, LocalDate date, String type, String text) {
    }

    static List<Note> sample() throws Exception {
        Path p = Path.of("..", "sample-data", "notes.csv");
        List<Note> out = new ArrayList<>();
        try (Reader r = Files.newBufferedReader(p)) {
            List<String> row = new ArrayList<>();
            StringBuilder cell = new StringBuilder();
            boolean quoted = false, header = true;
            int c;
            while ((c = r.read()) != -1) {
                char ch = (char) c;
                if (quoted) {
                    if (ch == '"') {
                        r.mark(1);
                        int n = r.read();
                        if (n == '"') cell.append('"');
                        else { quoted = false; if (n != -1) r.reset(); }
                    } else cell.append(ch);
                } else if (ch == '"') quoted = true;
                else if (ch == ',') { row.add(cell.toString()); cell.setLength(0); }
                else if (ch == '\n') {
                    row.add(cell.toString()); cell.setLength(0);
                    if (!header) out.add(new Note(row.get(0), row.get(1), LocalDate.parse(row.get(2)), row.get(3), row.get(4)));
                    header = false;
                    row = new ArrayList<>();
                } else if (ch != '\r') cell.append(ch);
            }
        }
        return out;
    }

    @Test
    void correspondenceInTheSampleDataIsAttributedAsDocumented() throws Exception {
        List<Note> notes = sample();
        DocumentStore store = mock(DocumentStore.class);
        when(store.notesSharingText(any(), any(), any(), any(), any(), anyBoolean(), anyInt())).thenAnswer(inv -> {
            String patient = inv.getArgument(1), self = inv.getArgument(2), text = inv.getArgument(4);
            LocalDate date = inv.getArgument(3);
            boolean earlier = inv.getArgument(5);
            Set<String> fp = new HashSet<>(TextFingerprints.fingerprints(text, 400));
            List<DocumentStore.NoteText> found = new ArrayList<>();
            for (Note n : notes) {
                if (!n.patient().equals(patient) || n.id().equals(self)) continue;
                if (earlier ? n.date().isAfter(date) : !n.date().isAfter(date)) continue;
                Set<String> other = new HashSet<>(TextFingerprints.fingerprints(n.text(), 0));
                other.retainAll(fp);
                if (other.size() >= 2) found.add(new DocumentStore.NoteText(n.id(), n.date(), n.text(), "DONE"));
            }
            return found;
        });
        CopyDetector detector = new CopyDetector(store, new CopyDetectionProperties());

        int bundles = 0, amended = 0;
        for (Note n : notes) {
            if (!n.type().equals("Correspondence") && !(n.type().equals("Clinic letter") && n.text().contains("Addendum"))) continue;
            CopyDetector.Analysis a = detector.analyse("1", n.patient(), n.id(), n.date(), n.text());
            int dear = n.text().indexOf("Dear Dr"), taking = n.text().indexOf("currently taking ") + 17;
            int drugEnd = n.text().indexOf(' ', taking);
            if (n.type().equals("Correspondence")) {
                bundles++;
                CopyOrigin letterDrug = a.originOf(taking, drugEnd);
                assertThat(letterDrug).as("letter drug in %s", n.id()).isNotNull();
                assertThat(letterDrug.docId()).as("copied from the clinic letter, %s", n.id()).isNotNull();
                assertThat(letterDrug.date()).isBefore(n.date().minusDays(200));
                int emailDrug = n.text().indexOf("He is taking ") + 13;
                CopyOrigin email = a.originOf(emailDrug, n.text().indexOf(' ', emailDrug));
                assertThat(email).as("email in %s", n.id()).isNotNull();
                assertThat(email.docId()).isNull();                                 // never uploaded on its own
                assertThat(email.date()).isBefore(letterDrug.date());
                int today = n.text().indexOf("remains on ") + 11;
                assertThat(a.originOf(today, n.text().indexOf(' ', today))).as("today's drug in %s", n.id()).isNull();
            } else {
                amended++;
                assertThat(a.originOf(taking, drugEnd)).as("copy-forward in %s", n.id()).isNull();
                assertThat(dear).isNotNegative();
            }
        }
        assertThat(bundles).isGreaterThan(10);
        assertThat(amended).isEqualTo(bundles);
    }

    @Test
    void medicationReviewsInTheSampleDataAreReadAsDatedHistories() throws Exception {
        List<Note> reviews = sample().stream().filter(n -> n.type().equals("Medication review")).toList();
        assertThat(reviews).hasSizeGreaterThanOrEqualTo(5);
        for (Note n : reviews) {
            List<EmbeddedDocuments.Segment> lines = DatedHistory.find(n.text());
            assertThat(lines).as(n.id()).hasSizeGreaterThanOrEqualTo(3);
            assertThat(lines).allMatch(s -> s.date().isBefore(n.date()));
            int current = n.text().indexOf("Current");
            int plan = n.text().indexOf("Plan:");
            assertThat(lines).noneMatch(s -> s.covers(current, current + 7) || s.covers(plan, plan + 5));
            var a = new CopyDetector.Analysis(List.of(), lines, n.date(), 30);
            var first = lines.get(0);
            assertThat(a.originOf(first.start() + 1, first.start() + 2)).isEqualTo(new CopyOrigin(null, first.date()));
        }
    }
}
