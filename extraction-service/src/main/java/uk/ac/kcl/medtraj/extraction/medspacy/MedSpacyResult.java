package uk.ac.kcl.medtraj.extraction.medspacy;

import java.util.List;

/** medSpaCy's drug mentions and, when the service supports them, its side-effect and response findings (else null). */
public record MedSpacyResult(List<MedSpacyHit> hits, List<MedSpacyFinding> findings) {
}
