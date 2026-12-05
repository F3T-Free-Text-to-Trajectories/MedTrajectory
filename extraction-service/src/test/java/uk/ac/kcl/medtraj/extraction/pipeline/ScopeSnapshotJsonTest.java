package uk.ac.kcl.medtraj.extraction.pipeline;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import uk.ac.kcl.medtraj.common.pipeline.ExtractionChoice;
import uk.ac.kcl.medtraj.common.pipeline.ScopeSnapshot;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** The extraction service reads scopes from the current API and from one that predates project extraction settings. */
class ScopeSnapshotJsonTest {

    private final ObjectMapper json = new ObjectMapper();

    @Test
    void readsTheProjectsExtractionSetUp() throws Exception {
        ScopeSnapshot s = json.readValue("""
                {"projectId": "1", "scopeVersion": 2, "concepts": [],
                 "extraction": {"mode": "HYBRID", "hybridBase": "MEDSPACY"}}""", ScopeSnapshot.class);
        assertThat(s.extraction()).isEqualTo(new ExtractionChoice("HYBRID", "MEDSPACY"));
        assertThat(json.writeValueAsString(s.extraction())).doesNotContain("Default");
    }

    @Test
    void anOlderApiWithoutExtractionMeansTheDefault() throws Exception {
        ScopeSnapshot s = json.readValue("{\"projectId\": \"1\", \"scopeVersion\": 1, \"concepts\": []}", ScopeSnapshot.class);
        assertThat(s.extraction()).isNull();
        assertThat(s.concepts()).isEqualTo(List.of());
    }
}
