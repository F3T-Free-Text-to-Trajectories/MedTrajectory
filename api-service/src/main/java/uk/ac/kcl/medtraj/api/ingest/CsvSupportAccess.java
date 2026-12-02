package uk.ac.kcl.medtraj.api.ingest;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Public view of the expected import fields and their accepted column names. */
public final class CsvSupportAccess {

    public record FieldSpec(List<String> aliases, boolean required) {
    }

    private CsvSupportAccess() {
    }

    /** Expected fields, in display order, for notes or medication records. */
    public static Map<String, FieldSpec> fields(boolean notes) {
        Map<String, FieldSpec> m = new LinkedHashMap<>();
        if (notes) m.put("note_id", new FieldSpec(CsvSupport.NOTE_ID, true));
        else m.put("record_id", new FieldSpec(CsvSupport.RECORD_ID, true));
        m.put("patient_id", new FieldSpec(CsvSupport.PATIENT, true));
        m.put("date", new FieldSpec(CsvSupport.DATE, true));
        if (notes) {
            m.put("text", new FieldSpec(CsvSupport.TEXT, true));
            m.put("note_type", new FieldSpec(CsvSupport.NOTE_TYPE, false));
        } else {
            m.put("medication", new FieldSpec(CsvSupport.DRUG, true));
            m.put("dose", new FieldSpec(CsvSupport.DOSE, false));
        }
        return m;
    }

    /** Returns why a source identifier would be rejected, or null when it is valid. */
    public static String idProblem(String value, String name) {
        try {
            CsvSupport.sourceId(value, name);
            return null;
        } catch (IllegalArgumentException e) {
            return e.getMessage();
        }
    }

    public static Optional<String> column(List<String> headers, List<String> aliases) {
        return CsvSupport.column(headers, aliases);
    }
}
