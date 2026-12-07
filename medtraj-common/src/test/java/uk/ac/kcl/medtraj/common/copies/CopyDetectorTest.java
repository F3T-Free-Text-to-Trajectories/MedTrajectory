package uk.ac.kcl.medtraj.common.copies;

import org.junit.jupiter.api.Test;
import uk.ac.kcl.medtraj.common.search.DocumentStore;
import uk.ac.kcl.medtraj.common.search.NoteDocument;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CopyDetectorTest {

    static final String OLD = TextFingerprintsTest.OLD_LETTER;
    static final LocalDate TODAY = LocalDate.of(2022, 6, 1);

    final DocumentStore store = mock(DocumentStore.class);
    final CopyDetector detector = new CopyDetector(store, new CopyDetectionProperties());

    static NoteDocument note(String id, LocalDate date, String text, String status) {
        return new NoteDocument("1", "1:" + id, id, "p1", date, "Attachment", text, "job", status, null, null, null, null, null);
    }

    private void earlier(DocumentStore.NoteText... notes) {
        when(store.notesSharingText(eq("1"), eq("p1"), anyString(), any(), anyString(), eq(true), anyInt()))
                .thenReturn(List.of(notes));
    }

    @Test
    void mentionsInTextCopiedFromAnOlderNoteBelongToThatNote() {
        String text = "Bundle from GP. " + OLD + " New today: started sertraline 50mg for low mood.";
        earlier(new DocumentStore.NoteText("1:old", LocalDate.of(2019, 3, 1), "Clinic letter. " + OLD, "DONE"));
        CopyDetector.Analysis a = detector.analyse(note("new", TODAY, text, "PENDING"));
        int clozapine = text.indexOf("clozapine"), sertraline = text.indexOf("sertraline");
        assertThat(a.originOf(clozapine, clozapine + 9)).isEqualTo(new CopyOrigin("1:old", LocalDate.of(2019, 3, 1)));
        assertThat(a.originOf(sertraline, sertraline + 10)).isNull();        // the new note's own text
    }

    @Test
    void textCopiedForwardFromARecentNoteIsFresh() {
        String text = "Ward round. " + OLD;
        earlier(new DocumentStore.NoteText("1:old", LocalDate.of(2019, 3, 1), OLD, "DONE"),
                new DocumentStore.NoteText("1:yesterday", TODAY.minusDays(1), "Previous day. " + OLD, "DONE"));
        CopyDetector.Analysis a = detector.analyse(note("new", TODAY, text, "PENDING"));
        int i = text.indexOf("clozapine");
        assertThat(a.originOf(i, i + 9)).isNull();
        assertThat(a.olderCopies()).extracting(CopyDetector.CopiedSpan::sourceDocId).containsOnly("1:old");
    }

    @Test
    void aPastedOlderDocumentWithNoUploadedOriginalIsPlacedAtItsOwnDate() {
        String text = "Scanned bundle.\n-----Original Message-----\nFrom: ZZZZZ\nSent: 14 March 2015 10:02\n"
                + "He remains on olanzapine 10mg daily.";
        earlier();
        CopyDetector.Analysis a = detector.analyse(note("new", TODAY, text, "PENDING"));
        int i = text.indexOf("olanzapine");
        assertThat(a.originOf(i, i + 10)).isEqualTo(new CopyOrigin(null, LocalDate.of(2015, 3, 14)));
        // a recent pasted email is the note's own business
        CopyDetector.Analysis recent = detector.analyse(note("new", LocalDate.of(2015, 3, 20), text, "PENDING"));
        assertThat(recent.originOf(i, i + 10)).isNull();
    }

    @Test
    void laterNotesExtractedFirstAreRecheckedWhenTheirSourceArrives() {
        NoteDocument old = note("old", LocalDate.of(2019, 3, 1), "Clinic letter. " + OLD, "PENDING");
        String laterText = "Bundle from GP. " + OLD;
        when(store.notesSharingText(eq("1"), eq("p1"), eq("1:old"), any(), anyString(), eq(false), anyInt()))
                .thenReturn(List.of(new DocumentStore.NoteText("1:later", TODAY, laterText, "DONE")));
        when(store.notesSharingText(eq("1"), eq("p1"), eq("1:later"), any(), anyString(), eq(true), anyInt()))
                .thenReturn(List.of(new DocumentStore.NoteText("1:old", old.date(), old.text(), "DONE")));
        int i = laterText.indexOf("clozapine");
        when(store.mentionRefs("1", "1:later")).thenReturn(List.of(new DocumentStore.MentionRef("1:later-0", i, i + 9, null, null)));

        assertThat(detector.recheckLaterNotes(old)).isEqualTo(1);
        verify(store).updateMentionOrigins(Map.of("1:later-0", new CopyOrigin("1:old", old.date())));
    }

    @Test
    void canBeSwitchedOff() {
        CopyDetectionProperties off = new CopyDetectionProperties();
        off.setEnabled(false);
        CopyDetector d = new CopyDetector(store, off);
        assertThat(d.analyse(note("new", TODAY, "Bundle. " + OLD, "PENDING")).originOf(10, 20)).isNull();
        assertThat(d.recheckLaterNotes(note("new", TODAY, OLD, "PENDING"))).isZero();
        verify(store, never()).notesSharingText(any(), any(), any(), any(), any(), anyBoolean(), anyInt());
    }
}
