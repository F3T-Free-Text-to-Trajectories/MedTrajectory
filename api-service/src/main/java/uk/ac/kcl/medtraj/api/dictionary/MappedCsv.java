package uk.ac.kcl.medtraj.api.dictionary;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVPrinter;
import org.apache.commons.csv.CSVRecord;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Adds mapped columns to an export that has already been written (docs/CONCEPT-DICTIONARY.md, section 6). The export
 * itself is untouched: every existing column is copied as it is, in its place, and the new columns come after it.
 * Each concept column gets the concept's preferred mapping in the project's dictionary release (exact first; see
 * {@link ReleaseSnapshot#primaryMappings}); a "|"-separated list of concepts gets a list of codes in the same order,
 * with an empty entry where a concept has no mapping.
 */
public final class MappedCsv {

    /**
     * A concept column of an export, the kind of concept it holds and the start of its new columns' names
     * ("" gives {@code hp_code}; "from" gives {@code from_dmd_code}).
     */
    private record Source(String column, String kind, boolean list, String stem) {
    }

    private static final List<Source> SOURCES = List.of(
            new Source("concept_id", "MEDICATION", false, ""),
            new Source("from_concept_id", "MEDICATION", false, "from"),
            new Source("to_concept_id", "MEDICATION", false, "to"),
            new Source("concept_ids", "MEDICATION", true, ""),
            new Source("first_antipsychotic", "MEDICATION", false, "first_antipsychotic"),
            new Source("side_effects", "SIDE_EFFECT", true, "side_effects"),
            new Source("negated_side_effects", "SIDE_EFFECT", true, "negated_side_effects"));

    private MappedCsv() {
    }

    public static void append(Reader in, Writer out, ReleaseSnapshot snap, String systemId) throws IOException {
        Map<String, String> sideEffectIds = snap.sideEffectIdsByLabel();
        ReleaseSnapshot.CodeSystemInfo system = snap.system(systemId)
                .orElseThrow(() -> new IllegalArgumentException("Release " + snap.version() + " has no system " + systemId));
        Map<String, ReleaseSnapshot.Mapping> primary = snap.primaryMappings(system.id());
        String prefix = system.id().toLowerCase(Locale.ROOT);
        try (CSVParser parser = CSVParser.parse(in, CSVFormat.DEFAULT); CSVPrinter csv = new CSVPrinter(out, CSVFormat.DEFAULT)) {
            List<String> header = null;
            List<int[]> used = new ArrayList<>();
            List<Source> sources = new ArrayList<>();
            for (CSVRecord r : parser) {
                List<String> row = new ArrayList<>(r.size() + 8);
                r.forEach(row::add);
                if (header == null) {
                    header = List.copyOf(row);
                    for (Source s : SOURCES) {
                        int i = header.indexOf(s.column());
                        if (i >= 0 && s.kind().equals(system.appliesTo())) {
                            used.add(new int[]{i});
                            sources.add(s);
                            String name = s.stem().isEmpty() ? prefix : s.stem() + "_" + prefix;
                            if (s.list()) row.add(name + "_codes");
                            else {
                                row.add(name + "_code");
                                row.add(name + "_label");
                                row.add(name + "_match");
                            }
                        }
                    }
                    row.add("dictionary_version");
                    csv.printRecord(row);
                    continue;
                }
                for (int k = 0; k < sources.size(); k++) {
                    Source s = sources.get(k);
                    int i = used.get(k)[0];
                    String value = i < r.size() ? r.get(i) : "";
                    if (s.list()) {
                        List<String> codes = new ArrayList<>();
                        for (String item : value.isEmpty() ? new String[0] : value.split("\\|", -1)) {
                            ReleaseSnapshot.Mapping m = primary.get(conceptId(sideEffectIds, s.kind(), item));
                            codes.add(m == null ? "" : system.curie(m.code()));
                        }
                        row.add(String.join("|", codes));
                    } else {
                        ReleaseSnapshot.Mapping m = primary.get(conceptId(sideEffectIds, s.kind(), value));
                        row.add(m == null ? "" : system.curie(m.code()));
                        row.add(m == null ? "" : m.codeLabel());
                        row.add(m == null ? "" : ConceptMapping.Predicate.valueOf(m.predicate()).curie());
                    }
                }
                row.add(snap.version());
                csv.printRecord(row);
            }
            csv.flush();
        }
    }

    /** Side effects are exported by label ("Weight gain"), looked up in the release; medications by concept ID. */
    private static String conceptId(Map<String, String> sideEffectIds, String kind, String value) {
        if (value == null || value.isBlank()) return "";
        return "SIDE_EFFECT".equals(kind) ? String.valueOf(sideEffectIds.get(value)) : value;
    }

    /** What a mapped export used, so it can be reproduced (written next to the CSV as manifest.json). */
    public static String manifest(ReleaseSnapshot snap, String systemId, String exportKind, Long projectId) throws IOException {
        ObjectMapper json = new ObjectMapper();
        ObjectNode m = json.createObjectNode();
        m.put("export", exportKind.toLowerCase(Locale.ROOT));
        m.put("project", projectId);
        m.put("medtrajectoryVersion", DictionaryService.medtrajectoryVersion());
        m.put("dictionaryRelease", snap.version());
        m.put("dictionaryReleaseCreated", snap.createdAt().toString());
        ReleaseSnapshot.CodeSystemInfo s = snap.system(systemId).orElseThrow();
        ObjectNode sys = m.putObject("mappedTo");
        sys.put("system", s.id());
        sys.put("name", s.name());
        sys.put("release", s.release());
        sys.put("licence", s.licence());
        sys.put("approvedMappings", snap.mappingsTo(s.id()).size());
        m.put("rule", "each concept's preferred approved mapping: exact, then close, narrow, broad, related");
        return json.writerWithDefaultPrettyPrinter().writeValueAsString(m);
    }
}
