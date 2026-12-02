package uk.ac.kcl.medtraj.api.ingest;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;

import java.io.IOException;
import java.io.PushbackReader;
import java.io.Reader;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/** CSV parsing helpers: header aliases, BOM handling and tolerant date parsing. */
final class CsvSupport {

    static final List<String> NOTE_ID = List.of("note_id", "noteid", "doc_id", "document_id", "cn_doc_id", "id");
    static final List<String> RECORD_ID = List.of("record_id", "recordid", "medication_id", "prescription_id",
            "medication_record_id", "id");
    static final List<String> PATIENT = List.of("patient_id", "patientid", "patient", "subject_id", "brcid", "person_id");
    static final List<String> DATE = List.of("date", "note_date", "document_date", "event_date", "prescription_date",
            "start_date", "viewdate");
    static final List<String> NOTE_TYPE = List.of("note_type", "notetype", "type", "document_type", "doc_type");
    static final List<String> TEXT = List.of("text", "note", "note_text", "body", "content", "document_text");
    static final List<String> DRUG = List.of("medication", "drug", "medication_name", "drug_name", "medicine", "med");
    static final List<String> DOSE = List.of("dose", "dosage", "strength");

    private static final Pattern ISO_PREFIX = Pattern.compile("^\\d{4}-\\d{2}-\\d{2}.*");
    private static final List<DateTimeFormatter> FORMATS = List.of(
            DateTimeFormatter.ofPattern("dd/MM/yyyy"),
            DateTimeFormatter.ofPattern("d/M/yyyy"),
            DateTimeFormatter.ofPattern("dd-MM-yyyy"),
            DateTimeFormatter.ofPattern("yyyy/MM/dd"),
            DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.ENGLISH),
            DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH));

    private CsvSupport() {
    }

    static CSVParser open(Reader reader) throws IOException {
        CSVFormat format = CSVFormat.DEFAULT.builder()
                .setHeader()
                .setSkipHeaderRecord(true)
                .setIgnoreHeaderCase(true)
                .setTrim(true)
                .setIgnoreEmptyLines(true)
                .setAllowMissingColumnNames(true)
                .build();
        return format.parse(stripBom(reader));
    }

    private static Reader stripBom(Reader reader) throws IOException {
        PushbackReader pr = new PushbackReader(reader, 1);
        int c = pr.read();
        if (c != -1 && c != '﻿') pr.unread(c);
        return pr;
    }

    /** Finds the actual header name for the first alias present (case-insensitive). */
    static Optional<String> column(List<String> headers, List<String> aliases) {
        for (String alias : aliases) {
            for (String h : headers) {
                if (h != null && h.trim().equalsIgnoreCase(alias)) return Optional.of(h);
            }
        }
        return Optional.empty();
    }

    static LocalDate parseDate(String raw) {
        if (raw == null || raw.isBlank()) throw new IllegalArgumentException("missing date");
        String s = raw.trim();
        if (ISO_PREFIX.matcher(s).matches()) return LocalDate.parse(s.substring(0, 10));
        for (DateTimeFormatter f : FORMATS) {
            try {
                String candidate = s.length() > 11 && s.contains(" ") && Character.isDigit(s.charAt(0))
                        && s.indexOf(':') > 0 ? s.substring(0, s.indexOf(' ')) : s;
                return LocalDate.parse(candidate, f);
            } catch (DateTimeParseException ignored) {
                // try next format
            }
        }
        throw new IllegalArgumentException("unrecognised date '" + s + "'");
    }

    private static final java.util.regex.Pattern SOURCE_ID = java.util.regex.Pattern.compile("[A-Za-z0-9._:@~+\\-]{1,200}");

    /** Validates an identifier from the source system; it becomes part of URLs and storage keys. */
    static String sourceId(String value, String name) {
        if (value == null || value.isEmpty()) throw new IllegalArgumentException("missing " + name);
        if (!SOURCE_ID.matcher(value).matches()) {
            throw new IllegalArgumentException(name + " '" + (value.length() > 40 ? value.substring(0, 40) + "…" : value)
                    + "' may only contain letters, digits and . _ - : @ ~ + (at most 200 characters)");
        }
        return value;
    }
}
