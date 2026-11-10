package uk.ac.kcl.medtraj.core.model;

import java.time.LocalDate;
import java.util.Objects;

/** A single de-identified free-text clinical document. */
public record ClinicalNote(String docId, String patientId, LocalDate date, String noteType, String text) {
    public ClinicalNote {
        Objects.requireNonNull(patientId, "patientId");
        Objects.requireNonNull(date, "date");
        text = text == null ? "" : text;
    }
}
