package uk.ac.kcl.medtraj.api.fhir;

import lombok.RequiredArgsConstructor;
import org.hl7.fhir.r4.model.Bundle;
import org.hl7.fhir.r4.model.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import uk.ac.kcl.medtraj.api.analytics.AnalyticsService;
import uk.ac.kcl.medtraj.api.analytics.ProjectDataRepository.NoteSummary;
import uk.ac.kcl.medtraj.api.dictionary.DictionaryProperties;
import uk.ac.kcl.medtraj.api.dictionary.DictionaryService;
import uk.ac.kcl.medtraj.api.dictionary.ReleaseSnapshot;
import uk.ac.kcl.medtraj.core.analytics.MedicationObservation;
import uk.ac.kcl.medtraj.core.analytics.PatientTrajectory;

import java.io.IOException;
import java.io.Writer;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** FHIR R4 export of a project's trajectories: one patient as a Bundle, or the whole project as NDJSON. */
@Service
@RequiredArgsConstructor
public class FhirExportService {

    private final AnalyticsService analytics;
    private final DictionaryService dictionary;
    private final DictionaryProperties props;
    private final uk.ac.kcl.medtraj.api.vocabulary.VocabularyService vocabulary;

    public Bundle patientBundle(Long projectId, String patientId) {
        PatientTrajectory t = analytics.allTrajectories(projectId).stream()
                .filter(x -> x.patientId().equals(patientId) && !x.episodes().isEmpty()).findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No medication episodes for this patient"));
        FhirExportBuilder b = builder(projectId);
        List<Resource> rs = new java.util.ArrayList<>(b.header());
        rs.addAll(b.patient(t, analytics.observations(projectId, patientId), notes(projectId, patientId)));
        return b.bundle(rs);
    }

    /** One resource per line (FHIR Bulk Data style), patient by patient. Returns the number of patients. */
    public int ndjson(Long projectId, Writer out) throws IOException {
        FhirExportBuilder b = builder(projectId);
        for (Resource r : b.header()) line(out, r);
        Map<String, List<MedicationObservation>> obs = analytics.observations(projectId, null).stream()
                .collect(Collectors.groupingBy(MedicationObservation::patientId));
        int patients = 0;
        for (PatientTrajectory t : analytics.allTrajectories(projectId)) {
            if (t.episodes().isEmpty()) continue;
            for (Resource r : b.patient(t, obs.getOrDefault(t.patientId(), List.of()), notes(projectId, t.patientId()))) {
                line(out, r);
            }
            patients++;
        }
        out.flush();
        return patients;
    }

    private static void line(Writer out, Resource r) throws IOException {
        out.write(FhirSupport.json(r, false));
        out.write('\n');
    }

    private FhirExportBuilder builder(Long projectId) {
        ReleaseSnapshot snap = dictionary.projectSnapshot(projectId);
        return new FhirExportBuilder(props.getCanonicalBase(), snap, projectId, Instant.now().truncatedTo(ChronoUnit.SECONDS),
                snap == null ? vocabulary.sideEffectIdsByLabel() : Map.of());
    }

    private Map<String, FhirExportBuilder.NoteRef> notes(Long projectId, String patientId) {
        Map<String, FhirExportBuilder.NoteRef> out = new HashMap<>();
        for (NoteSummary n : analytics.patientDocuments(projectId, patientId)) {
            out.put(n.docId(), new FhirExportBuilder.NoteRef(n.docId(), n.sourceId(), n.date(), n.noteType()));
        }
        return out;
    }
}
