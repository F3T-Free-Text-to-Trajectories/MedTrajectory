package uk.ac.kcl.medtraj.api.dictionary;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVPrinter;
import org.apache.commons.csv.CSVRecord;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Mapped exports append columns; every existing column is copied unchanged, in its place. */
public class MappedCsvTest {

    /** The same synthetic release, for the FHIR tests. */
    public static ReleaseSnapshot snapshotForOthers() {
        return snapshot();
    }

    static ReleaseSnapshot snapshot() {
        return new ReleaseSnapshot("1.0.0", Instant.parse("2026-12-01T00:00:00Z"), "https://example.org/medtrajectory", "test",
                List.of(new ReleaseSnapshot.Concept("olanzapine", "MEDICATION", "Olanzapine", null, null, "ACTIVE", null, "1.0.0"),
                        new ReleaseSnapshot.Concept("sedation", "SIDE_EFFECT", "Sedation", null, null, "ACTIVE", null, "1.0.0"),
                        new ReleaseSnapshot.Concept("weight_gain", "SIDE_EFFECT", "Weight gain", null, null, "ACTIVE", null, "1.0.0")),
                List.of(new ReleaseSnapshot.CodeSystemInfo("HP", "Human Phenotype Ontology", "http://human-phenotype-ontology.org",
                                "http://purl.obolibrary.org/obo/HP_", "SIDE_EFFECT", "HPO licence", true, "2099-01-01"),
                        new ReleaseSnapshot.CodeSystemInfo("LIC", "A licensed terminology", "http://example.org/licensed",
                                "http://example.org/licensed/", "SIDE_EFFECT", "licensed", false, "1")),
                List.of(mapping("sedation", "HP", "HP:9000001", "Example drowsiness", "CLOSE"),
                        mapping("sedation", "HP", "HP:9000003", "Example sedation", "EXACT"),
                        mapping("weight_gain", "HP", "HP:9000004", "Example weight gain", "EXACT"),
                        mapping("sedation", "LIC", "L1", "Licensed sedation", "EXACT")));
    }

    static ReleaseSnapshot.Mapping mapping(String concept, String system, String code, String label, String predicate) {
        return new ReleaseSnapshot.Mapping(concept, system, code, label, predicate, "MANUAL", "editor", "reviewer",
                Instant.parse("2026-11-30T10:00:00Z"), "2099-01-01", null);
    }

    @Test
    void existingColumnsAreCopiedUnchangedAndMappedOnesAppended() throws IOException {
        StringWriter original = new StringWriter();
        try (CSVPrinter p = new CSVPrinter(original, CSVFormat.DEFAULT)) {
            p.printRecord("patient_id", "concept_id", "medication", "side_effects", "note");
            p.printRecord("SYN-1", "olanzapine", "Olanzapine", "Sedation|Other: night sweats|Weight gain", "has, a \"quote\"\nand a line");
            p.printRecord("SYN-2", "olanzapine", "Olanzapine", "", "");
        }
        StringWriter mapped = new StringWriter();
        MappedCsv.append(new StringReader(original.toString()), mapped, snapshot(), "HP");

        List<CSVRecord> before = CSVParser.parse(original.toString(), CSVFormat.DEFAULT).getRecords();
        List<CSVRecord> after = CSVParser.parse(mapped.toString(), CSVFormat.DEFAULT).getRecords();
        assertThat(after).hasSameSizeAs(before);
        for (int i = 0; i < before.size(); i++) {
            assertThat(after.get(i).toList().subList(0, before.get(i).size())).isEqualTo(before.get(i).toList());
        }
        assertThat(after.get(0).toList()).endsWith("side_effects_hp_codes", "dictionary_version");
        // exact is preferred over close; an "Other" finding and an empty list map to empty entries
        assertThat(after.get(1).toList()).endsWith("HP:9000003||HP:9000004", "1.0.0");
        assertThat(after.get(2).toList()).endsWith("", "1.0.0");
    }

    @Test
    void openReleaseLeavesOutLicensedSystems() {
        ReleaseSnapshot open = snapshot().openOnly();
        assertThat(open.systems()).extracting(ReleaseSnapshot.CodeSystemInfo::id).containsExactly("HP");
        assertThat(open.mappings()).noneMatch(m -> m.systemId().equals("LIC"));
    }
}
