package uk.ac.kcl.medtraj.common.search;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MentionDocumentTest {

    /** A mention as an earlier version stored it: no afterStop field. */
    private static final String STORED_BEFORE = """
            {"projectId":"8","mentionId":"n1-0","docId":"n1","patientId":"p1","date":"2021-03-01","noteType":"Progress note",
             "conceptId":"olanzapine","conceptName":"Olanzapine","drugClass":"ANTIPSYCHOTIC","matchedText":"olanzapine",
             "start":10,"end":20,"evidence":"On olanzapine.","evidenceStart":0,"evidenceEnd":14,"action":"MENTION",
             "certainty":"CURRENT","sideEffects":[],"assertedSideEffects":[],"confidence":0.9,"extractor":"rules-v1"}""";

    @Test
    void aMentionStoredBeforeAfterStopExistedReadsWithAnEmptyList() throws Exception {
        ObjectMapper om = new ObjectMapper().registerModule(new JavaTimeModule())
                .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
        MentionDocument m = om.readValue(STORED_BEFORE, MentionDocument.class);
        assertEquals(List.of(), m.afterStop());
        assertEquals(List.of(), m.toMention().afterStop());
        assertEquals("", String.join("|", m.afterStop().stream().map(x -> x.label()).toList()));   // as the export does
    }
}
