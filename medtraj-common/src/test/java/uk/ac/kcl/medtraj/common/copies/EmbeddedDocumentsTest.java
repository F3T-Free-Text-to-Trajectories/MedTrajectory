package uk.ac.kcl.medtraj.common.copies;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class EmbeddedDocumentsTest {

    @Test
    void aForwardedEmailIsDatedBySentLine() {
        String note = "Please see below.\n\n-----Original Message-----\nFrom: ZZZZZ\nSent: 14 March 2015 10:02\nTo: ZZZZZ\n"
                + "Subject: review\nHe is on olanzapine 10mg and gaining weight.";
        List<EmbeddedDocuments.Segment> s = EmbeddedDocuments.find(note);
        assertThat(s).hasSize(1);
        assertThat(s.get(0).date()).isEqualTo(LocalDate.of(2015, 3, 14));
        int i = note.indexOf("olanzapine");
        assertThat(s.get(0).covers(i, i + 10)).isTrue();
        assertThat(s.get(0).covers(0, 6)).isFalse();
    }

    @Test
    void lettersAreDatedByTheirDictatedOrDatedLine() {
        assertThat(EmbeddedDocuments.find("Copy below.\nDictated: 03/02/2016\nCurrently on lithium 800mg.").get(0).date())
                .isEqualTo(LocalDate.of(2016, 2, 3));
        assertThat(EmbeddedDocuments.find("Attached is a copy of the clinic letter dated 3rd May 2012: on quetiapine.").get(0).date())
                .isEqualTo(LocalDate.of(2012, 5, 3));
        assertThat(EmbeddedDocuments.find("Typed: 1.2.98\nOn haloperidol.").get(0).date()).isEqualTo(LocalDate.of(1998, 2, 1));
    }

    @Test
    void fieldsOfTheNoteItselfAreNotOtherDocuments() {
        assertThat(EmbeddedDocuments.find("Date of admission: 01/01/2020\nDate of discharge: 03/02/2020\nOn clozapine.")).isEmpty();
        assertThat(EmbeddedDocuments.find("Seen 12/03/2020. Next review 15/04/2020.")).isEmpty();
    }

    @Test
    void severalPastedDocumentsEachRunToTheNext() {
        String note = "Bundle.\nLetter dated 01/02/2010\nOn risperidone.\nLetter dated 05/06/2012\nOn aripiprazole.";
        List<EmbeddedDocuments.Segment> s = EmbeddedDocuments.find(note);
        assertThat(s).extracting(EmbeddedDocuments.Segment::date)
                .containsExactly(LocalDate.of(2010, 2, 1), LocalDate.of(2012, 6, 5));
        assertThat(s.get(0).end()).isEqualTo(s.get(1).start());
    }
}
