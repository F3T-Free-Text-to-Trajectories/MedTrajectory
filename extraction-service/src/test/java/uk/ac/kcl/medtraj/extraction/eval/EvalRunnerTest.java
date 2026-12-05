package uk.ac.kcl.medtraj.extraction.eval;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import uk.ac.kcl.medtraj.extraction.ExtractionProperties;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class EvalRunnerTest {

    private final ObjectMapper json = new ObjectMapper();

    @Test
    void mapsAnArmOntoExtractionSettings() throws Exception {
        JsonNode arm = json.readTree("""
                {"name": "4b-hybrid", "mode": "hybrid", "hybrid_base": "medspacy",
                 "llm": {"base_url": "http://t4:8000/v1", "model": "google/medgemma-1.5-4b-it", "timeout_seconds": 90,
                         "max_chars": 4000, "json_mode": false, "system_role": false, "api_key": "k"},
                 "medspacy": {"base_url": "http://ms:8090"}}""");
        ExtractionProperties p = EvalRunner.properties(arm);
        assertThat(p.getMode()).isEqualTo(ExtractionProperties.Mode.HYBRID);
        assertThat(p.getHybridBase()).isEqualTo(ExtractionProperties.HybridBase.MEDSPACY);
        assertThat(p.getLlm().getBaseUrl()).isEqualTo("http://t4:8000/v1");
        assertThat(p.getLlm().getModel()).isEqualTo("google/medgemma-1.5-4b-it");
        assertThat(p.getLlm().getTimeout()).isEqualTo(Duration.ofSeconds(90));
        assertThat(p.getLlm().getMaxChars()).isEqualTo(4000);
        assertThat(p.getLlm().isJsonMode()).isFalse();
        assertThat(p.getLlm().isSystemRole()).isFalse();
        assertThat(p.getLlm().getApiKey()).isEqualTo("k");
        assertThat(p.getMedspacy().getBaseUrl()).isEqualTo("http://ms:8090");
    }

    @Test
    void runsEveryNoteOnceResumesAndSummarises(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("notes.jsonl"), """
                {"note_id": "n1", "patient_id": "p1", "date": "2023-01-05T00:00:00", "note_type": "Event", "text": "Started olanzapine 10mg nocte."}
                {"note_id": "n2", "patient_id": "p1", "date": "2023-02-05", "note_type": "Event", "text": "Previously tried clozapine."}
                {"note_id": "n3", "patient_id": "p2", "date": "2023-03-05", "note_type": "Event", "text": "No medication changes."}
                """);
        Files.writeString(dir.resolve("scope.json"), """
                [{"id": "olanzapine", "name": "Olanzapine", "drugClass": "ANTIPSYCHOTIC", "synonyms": ["Zyprexa"]},
                 {"id": "clozapine", "name": "Clozapine", "drugClass": "ANTIPSYCHOTIC", "synonyms": []}]""");
        Files.writeString(dir.resolve("arms.json"), """
                {"notes": "notes.jsonl", "scope": "scope.json", "out": "runs",
                 "arms": [{"name": "rules", "mode": "RULES", "concurrency": 2},
                          {"name": "other", "mode": "RULES"}]}""");

        EvalRunner.main(new String[]{dir.resolve("arms.json").toString(), "rules"});
        Path out = dir.resolve("runs/rules/mentions.jsonl");
        List<String> lines = Files.readAllLines(out);
        assertThat(lines).hasSize(3);
        assertThat(Files.exists(dir.resolve("runs/other"))).isFalse();     // only the named arm ran
        JsonNode n1 = lines.stream().map(this::read).filter(r -> r.path("note_id").asText().equals("n1")).findFirst().orElseThrow();
        assertThat(n1.path("mentions").get(0).path("conceptId").asText()).isEqualTo("olanzapine");
        assertThat(n1.path("mentions").get(0).path("doseValue").asDouble()).isEqualTo(10.0);

        // a second run resumes: nothing is repeated
        Files.writeString(out, lines.get(0) + "\n" + lines.get(1) + "\n");
        EvalRunner.main(new String[]{dir.resolve("arms.json").toString(), "rules"});
        assertThat(Files.readAllLines(out)).hasSize(3);
        assertThat(Files.readAllLines(out).stream().map(l -> read(l).path("note_id").asText()).distinct()).hasSize(3);

        JsonNode summary = json.readTree(dir.resolve("runs/rules/summary.json").toFile());
        assertThat(summary.path("notes").asInt()).isEqualTo(3);
        assertThat(summary.path("notes_run_this_time").asInt()).isEqualTo(1);
        assertThat(summary.path("mentions").asInt()).isEqualTo(2);
        assertThat(summary.path("errors").asInt()).isZero();
    }

    private JsonNode read(String line) {
        try {
            return json.readTree(line);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
