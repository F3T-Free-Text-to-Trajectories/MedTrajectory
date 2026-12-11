package uk.ac.kcl.medtraj.common.copies;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import uk.ac.kcl.medtraj.common.search.DocumentStore;
import uk.ac.kcl.medtraj.common.search.NoteDocument;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Finds text a note shares with the same patient's earlier notes, so that medication mentions in an old letter or
 * note pasted into a new one are not read as current at the new note's date.
 * <ul>
 * <li>Copied from a note more than {@code forwardDays} older: the mention belongs to that note (which has it
 *     already, on its own date) and is left out of trajectories.</li>
 * <li>Copied from a recent note (copy-forward: yesterday's note edited): the mention counts as fresh.</li>
 * <li>Not found in any uploaded note, but inside a dated older document pasted in (an email thread, a letter):
 *     the mention is placed on the timeline at that document's date.</li>
 * </ul>
 * Notes are not extracted in date order, so each note also re-checks the later notes that share text with it.
 */
@Slf4j
@Component
public class CopyDetector {

    private final DocumentStore store;
    private final CopyDetectionProperties props;

    public CopyDetector(DocumentStore store, CopyDetectionProperties props) {
        this.store = store;
        this.props = props;
        store.setMaxFingerprints(props.getMaxFingerprints());
    }

    /** A copied stretch of a note, and the note (or pasted document date) it comes from. */
    public record CopiedSpan(int start, int end, String sourceDocId, LocalDate sourceDate, boolean recent) {
    }

    /** What was found in one note. */
    public record Analysis(List<CopiedSpan> copied, List<EmbeddedDocuments.Segment> embedded, LocalDate noteDate,
                           int forwardDays) {

        public static final Analysis NONE = new Analysis(List.of(), List.of(), null, 0);

        /** The origin of text from {@code start} to {@code end}; null if it is the note's own. */
        public CopyOrigin originOf(int start, int end) {
            List<CopiedSpan> covering = copied.stream().filter(c -> c.start() <= start && end <= c.end()).toList();
            if (!covering.isEmpty()) {
                if (covering.stream().anyMatch(CopiedSpan::recent)) return null;          // copy-forward: fresh
                CopiedSpan first = covering.stream().min(Comparator.comparing(CopiedSpan::sourceDate,
                        Comparator.nullsLast(Comparator.naturalOrder()))).orElseThrow();
                return new CopyOrigin(first.sourceDocId(), first.sourceDate());
            }
            if (noteDate == null) return null;
            for (EmbeddedDocuments.Segment s : embedded) {
                if (s.covers(start, end) && ChronoUnit.DAYS.between(s.date(), noteDate) > forwardDays) {
                    return new CopyOrigin(null, s.date());
                }
            }
            return null;
        }

        /** Copied stretches that do not count as the note's own (copied from older notes), merged per source. */
        public List<CopiedSpan> olderCopies() {
            return copied.stream().filter(c -> !c.recent()).toList();
        }
    }

    public boolean enabled() {
        return props.isEnabled();
    }

    /** Compares a note with the patient's earlier notes (and looks for dated documents pasted into it). */
    public Analysis analyse(NoteDocument note) {
        return analyse(note.projectId(), note.patientId(), note.docId(), note.date(), note.text());
    }

    public Analysis analyse(String projectId, String patientId, String docId, LocalDate date, String text) {
        if (!props.isEnabled() || text == null || text.isBlank()) return Analysis.NONE;
        List<CopiedSpan> copied = new ArrayList<>();
        for (DocumentStore.NoteText other : store.notesSharingText(projectId, patientId, docId, date, text, true,
                props.getMaxCandidates())) {
            if (other.date() == null) continue;
            boolean recent = ChronoUnit.DAYS.between(other.date(), date) <= props.getForwardDays();
            for (TextFingerprints.Span s : TextFingerprints.shared(text, other.text(), props.getMinWords())) {
                copied.add(new CopiedSpan(s.start(), s.end(), other.docId(), other.date(), recent));
            }
        }
        // pasted documents first: a header such as "Letter dated ..." is more specific than a dated history line
        List<EmbeddedDocuments.Segment> dated = new ArrayList<>(EmbeddedDocuments.find(text));
        dated.addAll(DatedHistory.find(text));
        return new Analysis(copied, dated, date, props.getForwardDays());
    }

    /**
     * Re-checks the patient's later, already extracted notes that copy text from this one: they may have been
     * extracted before this note was uploaded, when its text could not be found yet. Returns how many mentions
     * changed origin.
     */
    public int recheckLaterNotes(NoteDocument note) {
        if (!props.isEnabled() || note.text() == null || note.text().isBlank()) return 0;
        int changed = 0;
        for (DocumentStore.NoteText later : store.notesSharingText(note.projectId(), note.patientId(), note.docId(),
                note.date(), note.text(), false, props.getMaxCandidates())) {
            if (later.date() == null || !NoteDocument.DONE.equals(later.extractionStatus())) continue;
            if (ChronoUnit.DAYS.between(note.date(), later.date()) <= props.getForwardDays()) continue;   // copy-forward
            if (TextFingerprints.shared(later.text(), note.text(), props.getMinWords()).isEmpty()) continue;
            Analysis a = analyse(note.projectId(), note.patientId(), later.docId(), later.date(), later.text());
            Map<String, CopyOrigin> updates = new HashMap<>();
            for (DocumentStore.MentionRef m : store.mentionRefs(note.projectId(), later.docId())) {
                CopyOrigin now = a.originOf(m.start(), m.end());
                CopyOrigin was = m.copiedFrom() == null && m.sourceDate() == null ? null
                        : new CopyOrigin(m.copiedFrom(), m.sourceDate());
                if (!Objects.equals(now, was)) updates.put(m.mentionId(), now);
            }
            store.updateMentionOrigins(updates);
            changed += updates.size();
        }
        if (changed > 0) log.debug("{}: {} mention(s) in later notes now attributed to it", note.docId(), changed);
        return changed;
    }
}
