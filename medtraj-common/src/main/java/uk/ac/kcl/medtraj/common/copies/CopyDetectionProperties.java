package uk.ac.kcl.medtraj.common.copies;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Copied-text detection, set for the whole deployment ({@code medtraj.copies.*}). */
@Data
@ConfigurationProperties(prefix = "medtraj.copies")
public class CopyDetectionProperties {
    /** Detect text copied from a patient's earlier notes (and dated documents pasted in). */
    private boolean enabled = true;
    /**
     * Text copied from a note at most this many days older is a copy-forward (yesterday's note edited): its
     * mentions count as fresh. Copied from an older note, they belong to that note and are left out of trajectories.
     */
    private int forwardDays = 30;
    /** Shortest stretch, in words, counted as copied. */
    private int minWords = 30;
    /** Earlier (and later) notes of the patient compared with each note, the most similar first. */
    private int maxCandidates = 10;
    /** Fingerprints stored per note (an evenly spread sample of longer notes'). */
    private int maxFingerprints = 600;
}
