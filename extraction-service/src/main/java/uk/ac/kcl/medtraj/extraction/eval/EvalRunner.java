package uk.ac.kcl.medtraj.extraction.eval;

import ch.qos.logback.classic.Level;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.client.RestClient;
import uk.ac.kcl.medtraj.core.model.ClinicalNote;
import uk.ac.kcl.medtraj.core.model.MedicationMention;
import uk.ac.kcl.medtraj.core.model.OntologyConcept;
import uk.ac.kcl.medtraj.core.nlp.ConceptMatcher;
import uk.ac.kcl.medtraj.core.nlp.MedicationExtractor;
import uk.ac.kcl.medtraj.extraction.ExtractionProperties;
import uk.ac.kcl.medtraj.extraction.ExtractorConfig;
import uk.ac.kcl.medtraj.extraction.llm.OpenAiCompatibleLlmClient;
import uk.ac.kcl.medtraj.extraction.medspacy.HttpMedSpacyClient;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Runs the same notes through several extraction configurations ("arms") with exactly the extractors the
 * extraction service uses, for a head-to-head evaluation. Nothing in MedTrajectory is changed.
 *
 * <pre>
 * java -cp app.jar -Dloader.main=uk.ac.kcl.medtraj.extraction.eval.EvalRunner \
 *      org.springframework.boot.loader.launch.PropertiesLauncher /eval/arms.json [arm ...]
 * </pre>
 *
 * arms.json: {"notes": "notes.jsonl", "scope": "scope.json", "out": "runs", "arms": [
 *   {"name": "4b-hybrid", "mode": "HYBRID", "hybrid_base": "RULES", "concurrency": 2,
 *    "llm": {"base_url": "http://t4:8000/v1", "model": "google/medgemma-1.5-4b-it", "timeout_seconds": 300,
 *            "max_chars": 6000, "json_mode": true, "system_role": true, "api_key": null},
 *    "medspacy": {"base_url": "http://medspacy:8090"}}]}
 *
 * notes.jsonl: one {"note_id", "patient_id", "date" (yyyy-mm-dd), "note_type", "text"} per line.
 * scope.json: [{"id", "name", "drugClass", "subClass", "atcCode", "synonyms": [...]}] (MedTrajectory's ontology).
 *
 * Writes out/&lt;arm&gt;/mentions.jsonl (one line per note, appended, so an interrupted run resumes where it stopped)
 * and out/&lt;arm&gt;/summary.json. Relative paths are resolved against the folder of arms.json.
 */
public final class EvalRunner {

    private static final Logger log = LoggerFactory.getLogger(EvalRunner.class);
    private static final ObjectMapper JSON = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
            .disable(SerializationFeature.FAIL_ON_EMPTY_BEANS);

    private EvalRunner() {
    }

    public static void main(String[] args) throws Exception {
        ((ch.qos.logback.classic.Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME)).setLevel(Level.INFO);
        if (args.length < 1) {
            System.err.println("usage: EvalRunner arms.json [arm-name ...]");
            System.exit(2);
        }
        Path cfgPath = Path.of(args[0]).toAbsolutePath();
        Path base = cfgPath.getParent();
        JsonNode cfg = JSON.readTree(cfgPath.toFile());
        List<ClinicalNote> notes = readNotes(base.resolve(cfg.path("notes").asText("notes.jsonl")));
        List<OntologyConcept> concepts = JSON.readValue(base.resolve(cfg.path("scope").asText("scope.json")).toFile(),
                new TypeReference<>() {});
        ConceptMatcher scope = new ConceptMatcher(concepts);
        Path out = base.resolve(cfg.path("out").asText("runs"));
        Set<String> only = new HashSet<>(Arrays.asList(args).subList(1, args.length));
        log.info("{} notes, {} concepts in scope", notes.size(), concepts.size());
        for (JsonNode arm : cfg.path("arms")) {
            if (!only.isEmpty() && !only.contains(arm.path("name").asText())) continue;
            runArm(arm, notes, scope, out.resolve(arm.path("name").asText()));
        }
    }

    static List<ClinicalNote> readNotes(Path p) throws IOException {
        List<ClinicalNote> notes = new ArrayList<>();
        for (String line : Files.readAllLines(p, StandardCharsets.UTF_8)) {
            if (line.isBlank()) continue;
            JsonNode n = JSON.readTree(line);
            notes.add(new ClinicalNote(n.path("note_id").asText(), n.path("patient_id").asText(),
                    LocalDate.parse(n.path("date").asText().substring(0, 10)), n.path("note_type").asText(""),
                    n.path("text").asText("")));
        }
        return notes;
    }

    static ExtractionProperties properties(JsonNode arm) {
        ExtractionProperties p = new ExtractionProperties();
        p.setMode(ExtractionProperties.Mode.valueOf(arm.path("mode").asText("RULES").toUpperCase()));
        p.setHybridBase(ExtractionProperties.HybridBase.valueOf(arm.path("hybrid_base").asText("RULES").toUpperCase()));
        JsonNode l = arm.path("llm");
        ExtractionProperties.Llm llm = p.getLlm();
        if (l.has("base_url")) llm.setBaseUrl(l.get("base_url").asText());
        if (l.has("model")) llm.setModel(l.get("model").asText());
        if (l.hasNonNull("api_key")) llm.setApiKey(l.get("api_key").asText());
        if (l.has("timeout_seconds")) llm.setTimeout(Duration.ofSeconds(l.get("timeout_seconds").asLong()));
        if (l.has("max_chars")) llm.setMaxChars(l.get("max_chars").asInt());
        if (l.has("json_mode")) llm.setJsonMode(l.get("json_mode").asBoolean());
        if (l.has("system_role")) llm.setSystemRole(l.get("system_role").asBoolean());
        if (l.has("temperature")) llm.setTemperature(l.get("temperature").asDouble());
        JsonNode m = arm.path("medspacy");
        if (m.has("base_url")) p.getMedspacy().setBaseUrl(m.get("base_url").asText());
        if (m.has("timeout_seconds")) p.getMedspacy().setTimeout(Duration.ofSeconds(m.get("timeout_seconds").asLong()));
        return p;
    }

    static void runArm(JsonNode arm, List<ClinicalNote> notes, ConceptMatcher scope, Path dir) throws Exception {
        String name = arm.path("name").asText();
        ExtractionProperties props = properties(arm);
        OpenAiCompatibleLlmClient llm = new OpenAiCompatibleLlmClient(RestClient.builder(), props, JSON);
        MedicationExtractor extractor = ExtractorConfig.build(props, llm,
                new HttpMedSpacyClient(RestClient.builder(), props, JSON));
        Files.createDirectories(dir);
        Path mentionsFile = dir.resolve("mentions.jsonl");
        Set<String> done = new HashSet<>();
        if (Files.exists(mentionsFile)) {
            for (String line : Files.readAllLines(mentionsFile, StandardCharsets.UTF_8)) {
                if (!line.isBlank()) done.add(JSON.readTree(line).path("note_id").asText());
            }
        }
        List<ClinicalNote> todo = notes.stream().filter(n -> !done.contains(n.docId())).toList();
        int threads = Math.max(1, arm.path("concurrency").asInt(1));
        log.info("[{}] {} ({}), {} notes to run ({} already done), {} at a time",
                name, props.getMode(), extractor.name(), todo.size(), done.size(), threads);

        AtomicInteger finished = new AtomicInteger();
        long t0 = System.nanoTime();
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try (BufferedWriter w = Files.newBufferedWriter(mentionsFile, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.APPEND)) {
            List<Future<?>> futures = new ArrayList<>();
            for (ClinicalNote note : todo) {
                futures.add(pool.submit(() -> {
                    long s = System.nanoTime();
                    ObjectNode row = JSON.createObjectNode();
                    row.put("note_id", note.docId());
                    try {
                        List<MedicationMention> ms = extractor.extract(note, scope);
                        row.put("ms", (System.nanoTime() - s) / 1_000_000);
                        ArrayNode labels = row.putArray("extractors");
                        ms.stream().map(MedicationMention::extractor).distinct().forEach(labels::add);
                        row.set("mentions", JSON.valueToTree(ms));
                    } catch (Exception e) {
                        row.put("ms", (System.nanoTime() - s) / 1_000_000);
                        row.put("error", e.toString());
                        row.putArray("mentions");
                    }
                    synchronized (w) {
                        w.write(row.toString());
                        w.newLine();
                        w.flush();
                    }
                    int n = finished.incrementAndGet();
                    if (n % 100 == 0 || n == todo.size()) log.info("[{}] {}/{} notes", name, n, todo.size());
                    return null;
                }));
            }
            for (Future<?> f : futures) f.get();
        } finally {
            pool.shutdown();
        }
        writeSummary(name, arm, extractor, llm, mentionsFile, dir.resolve("summary.json"),
                (System.nanoTime() - t0) / 1_000_000, todo.size());
    }

    static void writeSummary(String name, JsonNode arm, MedicationExtractor extractor, OpenAiCompatibleLlmClient llm,
                             Path mentionsFile, Path summaryFile, long wallMs, int ranNow) throws IOException {
        List<Long> times = new ArrayList<>();
        Map<String, Integer> labels = new LinkedHashMap<>();
        int notes = 0, errors = 0, mentions = 0, fallbackNotes = 0;
        for (String line : Files.readAllLines(mentionsFile, StandardCharsets.UTF_8)) {
            if (line.isBlank()) continue;
            JsonNode r = JSON.readTree(line);
            notes++;
            times.add(r.path("ms").asLong());
            if (r.has("error")) errors++;
            mentions += r.path("mentions").size();
            boolean fb = false;
            for (JsonNode l : r.path("extractors")) {
                labels.merge(l.asText(), 1, Integer::sum);
                fb |= l.asText().contains("-fallback)");
            }
            if (fb) fallbackNotes++;
        }
        times.sort(Long::compare);
        ObjectNode s = JSON.createObjectNode();
        s.put("arm", name);
        s.put("extractor", extractor.name());
        s.set("config", redact(arm));
        s.put("notes", notes);
        s.put("mentions", mentions);
        s.put("errors", errors);
        s.put("notes_with_fallback", fallbackNotes);
        s.set("extractor_labels", JSON.valueToTree(labels));
        s.put("ms_mean", times.isEmpty() ? 0 : times.stream().mapToLong(Long::longValue).sum() / times.size());
        s.put("ms_p50", pct(times, 0.50));
        s.put("ms_p95", pct(times, 0.95));
        s.put("ms_max", times.isEmpty() ? 0 : times.get(times.size() - 1));
        long[] t = llm.totals();
        ObjectNode calls = s.putObject("llm_calls_this_run");
        calls.put("ok", t[0]).put("failed", t[1]).put("prompt_tokens", t[2]).put("completion_tokens", t[3]);
        s.put("wall_ms_this_run", wallMs);
        s.put("notes_run_this_time", ranNow);
        JSON.writerWithDefaultPrettyPrinter().writeValue(summaryFile.toFile(), s);
        log.info("[{}] done: {} notes, {} mentions, {} errors, {} with fallback; p50 {} ms, p95 {} ms",
                name, notes, mentions, errors, fallbackNotes, pct(times, 0.5), pct(times, 0.95));
    }

    private static JsonNode redact(JsonNode arm) {
        JsonNode c = arm.deepCopy();
        if (c.path("llm").hasNonNull("api_key")) ((ObjectNode) c.get("llm")).put("api_key", "***");
        return c;
    }

    private static long pct(List<Long> sorted, double q) {
        if (sorted.isEmpty()) return 0;
        return sorted.get(Math.min(sorted.size() - 1, (int) Math.floor(q * (sorted.size() - 1) + 0.5)));
    }
}
