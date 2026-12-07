package uk.ac.kcl.medtraj.common.copies;

import java.time.LocalDate;

/**
 * Where a mention's text really comes from. With a {@code docId}: copied from that earlier note, which has the
 * mention itself, so this copy is left out of trajectories. Without one: an older document pasted into the note
 * (its original was never uploaded), so the mention is placed on the timeline at {@code date} instead.
 */
public record CopyOrigin(String docId, LocalDate date) {
}
