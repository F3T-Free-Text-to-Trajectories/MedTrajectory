package uk.ac.kcl.medtraj.core.showcase;

import org.junit.jupiter.api.Test;
import uk.ac.kcl.medtraj.core.analytics.*;
import uk.ac.kcl.medtraj.core.model.*;
import uk.ac.kcl.medtraj.core.nlp.*;

import java.io.Reader;
import java.nio.file.*;
import java.time.LocalDate;
import java.util.*;
import java.util.regex.*;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The sample dataset's demo patient, SYN-0013, still shows what it is there to demo when read by the rules and the
 * post-extraction steps (as in the extraction service, without copy detection, which SampleDataCopiesTest covers).
 */
public class ShowcasePatientTest {

    public static List<List<String>> csv(Path p) throws Exception {
        List<List<String>> out = new ArrayList<>();
        try (Reader r = Files.newBufferedReader(p)) {
            List<String> row = new ArrayList<>(); StringBuilder cell = new StringBuilder(); boolean q = false, header = true; int c;
            while ((c = r.read()) != -1) {
                char ch = (char) c;
                if (q) { if (ch == '"') { r.mark(1); int n = r.read(); if (n == '"') cell.append('"'); else { q = false; if (n != -1) r.reset(); } } else cell.append(ch); }
                else if (ch == '"') q = true;
                else if (ch == ',') { row.add(cell.toString()); cell.setLength(0); }
                else if (ch == '\n') { row.add(cell.toString()); cell.setLength(0); if (!header) out.add(row); header = false; row = new ArrayList<>(); }
                else if (ch != '\r') cell.append(ch);
            }
        }
        return out;
    }

    public static List<OntologyConcept> ontology() throws Exception {
        String j = Files.readString(Path.of("..", "api-service", "src", "main", "resources", "ontology", "psychotropics.json"));
        List<OntologyConcept> out = new ArrayList<>();
        Matcher m = Pattern.compile("\\{[^{}]*\\}").matcher(j);
        while (m.find()) {
            String o = m.group();
            String id = f(o, "id"), name = f(o, "name"), cls = f(o, "drugClass"), sub = f(o, "subClass"), atc = f(o, "atcCode");
            List<String> syn = new ArrayList<>();
            Matcher s = Pattern.compile("\"synonyms\"\\s*:\\s*\\[([^\\]]*)\\]").matcher(o);
            if (s.find()) { Matcher x = Pattern.compile("\"([^\"]*)\"").matcher(s.group(1)); while (x.find()) syn.add(x.group(1)); }
            out.add(new OntologyConcept(id, name, cls, sub, atc, syn));
        }
        return out;
    }

    static String f(String o, String k) {
        Matcher m = Pattern.compile("\"" + k + "\"\\s*:\\s*\"([^\"]*)\"").matcher(o);
        return m.find() ? m.group(1) : null;
    }

    record Read(List<MedicationMention> mentions, PatientTrajectory trajectory) {
    }

    static Read read(String pid) throws Exception {
        ConceptMatcher scope = new ConceptMatcher(ontology());
        RuleBasedMedicationExtractor rules = new RuleBasedMedicationExtractor();
        List<MedicationObservation> obs = new ArrayList<>();
        List<MedicationMention> all = new ArrayList<>();
        LocalDate last = LocalDate.MIN;
        for (List<String> r : csv(Path.of("..", "sample-data", "notes.csv"))) {
            if (!r.get(1).equals(pid)) continue;
            ClinicalNote note = new ClinicalNote(r.get(0), pid, LocalDate.parse(r.get(2)), r.get(3), r.get(4));
            String text = NoteText.forAnalysis(note.text());
            List<MedicationMention> ms = rules.extract(new ClinicalNote(note.docId(), pid, note.date(), note.noteType(), text), scope);
            ms = MedicationHistory.labelHistory(ms, text, note.date());
            ms = AllergySections.labelAllergies(ms, text);
            ms = RequestedChanges.apply(ms, text);
            ms = PostStopEffects.apply(ms, text);
            ms = NoteText.restore(ms, text, note.text());
            for (MedicationMention m : ms) obs.add(MedicationObservation.fromMention(note, m));
            all.addAll(ms);
            if (note.date().isAfter(last)) last = note.date();
        }
        for (List<String> r : csv(Path.of("..", "sample-data", "medications.csv"))) {
            if (!r.get(1).equals(pid)) continue;
            LocalDate d = LocalDate.parse(r.get(3));
            OntologyConcept c = scope.normaliseDrug(r.get(2)).orElseThrow(() -> new AssertionError("unmapped " + r.get(2)));
            obs.add(MedicationObservation.fromStructured(new StructuredMedication(r.get(0), pid, r.get(2), c.id(), d, null), c));
            if (d.isAfter(last)) last = d;
        }
        return new Read(all, new TrajectoryBuilder(AnalyticsConfig.defaults()).build(pid, obs, last));
    }

    static MedicationEpisode episode(PatientTrajectory t, String drug, String start) {
        return t.episodes().stream().filter(e -> e.conceptId().equals(drug) && e.start().equals(LocalDate.parse(start)))
                .findFirst().orElseThrow(() -> new AssertionError("no " + drug + " episode from " + start + ": " + t.episodes()));
    }

    @Test
    void theDemoPatientShowsWhatItIsThereToDemo() throws Exception {
        Read r = read("SYN-0013");
        PatientTrajectory t = r.trajectory();
        // the simulated course, then treatment resistance, a refusal, amisulpride and a late clozapine start
        assertEquals("olanzapine", t.metrics().firstAntipsychotic());
        assertEquals(LocalDate.parse("2022-03-24"), t.metrics().trsCriteriaDate());
        assertEquals(LocalDate.parse("2025-05-12"), t.metrics().clozapineStartDate());
        assertEquals(5, t.metrics().trialsBeforeClozapine());
        assertEquals(List.of("FAILURE_INTOLERANCE", "FAILURE_INEFFECTIVE", "FAILURE_INEFFECTIVE", "TRS_CRITERIA_MET",
                        "FAILURE_INEFFECTIVE", "FAILURE_INEFFECTIVE", "CLOZAPINE_STARTED"),
                t.patterns().stream().map(p -> p.type().name()).toList());
        // clozapine augmented with aripiprazole
        assertTrue(t.polypharmacy().stream().anyMatch(p -> p.type().name().equals("ANTIPSYCHOTIC")
                && p.conceptIds().equals(List.of("aripiprazole", "clozapine"))));
        assertTrue(t.polypharmacy().stream().anyMatch(p -> p.type().name().equals("PSYCHOTROPIC")));
        // side effects: a switch for sedation, a carried one, an "Other" one
        assertEquals(DiscontinuationReason.ADVERSE_EFFECT, episode(t, "olanzapine", "2020-11-15").discontinuationReason());
        assertTrue(episode(t, "lurasidone", "2021-03-20").sideEffects().contains("Akathisia"));
        assertEquals(List.of("Hypersalivation", "Other: night sweats"), episode(t, "clozapine", "2025-05-12").sideEffects());
        // what followed three stops, shown with the course they followed: after olanzapine the sedation settled (a
        // positive dechallenge) but the weight gain persisted (a negative one); after lurasidone the akathisia
        // resolved; after risperidone a relapse
        assertEquals(List.of("SIDE_EFFECT_PERSISTED: Weight gain", "SIDE_EFFECT_RESOLVED: Sedation"),
                episode(t, "olanzapine", "2020-11-15").afterStop());
        assertEquals(List.of("SIDE_EFFECT_RESOLVED: Akathisia"), episode(t, "lurasidone", "2021-03-20").afterStop());
        assertEquals(List.of("RELAPSE"), episode(t, "risperidone", "2021-12-01").afterStop());
        // the medication review's history lines and allergy entry add outcomes, not exposure
        assertTrue(episode(t, "lurasidone", "2021-03-20").laterOutcomes() > 0);
        // a refusal, hypotheticals, a request to try, a drug named in discussion: none adds exposure
        assertTrue(r.mentions().stream().anyMatch(m -> m.conceptId().equals("clozapine") && m.certainty() == Certainty.NEGATED));
        assertTrue(r.mentions().stream().anyMatch(m -> m.conceptId().equals("cariprazine") && m.certainty() == Certainty.HYPOTHETICAL));
        assertTrue(t.episodes().stream().noneMatch(e -> e.conceptId().equals("cariprazine")));
        assertEquals(1, t.episodes().stream().filter(e -> e.conceptId().equals("clozapine")).count());
        // a request to stop is not a stop
        assertEquals(MedicationEpisode.EndReason.ONGOING, episode(t, "clozapine", "2025-05-12").endReason());
    }
}
