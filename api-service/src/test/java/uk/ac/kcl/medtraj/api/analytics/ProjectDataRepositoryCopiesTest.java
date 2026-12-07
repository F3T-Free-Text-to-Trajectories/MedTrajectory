package uk.ac.kcl.medtraj.api.analytics;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import uk.ac.kcl.medtraj.common.copies.CopyDetector;
import uk.ac.kcl.medtraj.common.copies.CopyOrigin;
import uk.ac.kcl.medtraj.common.search.Indices;
import uk.ac.kcl.medtraj.common.search.MentionDocument;
import uk.ac.kcl.medtraj.common.search.NoteDocument;
import uk.ac.kcl.medtraj.common.search.OpenSearchClient;
import uk.ac.kcl.medtraj.core.analytics.MedicationObservation;
import uk.ac.kcl.medtraj.core.model.MedicationMention;
import uk.ac.kcl.medtraj.core.model.OntologyConcept;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ProjectDataRepositoryCopiesTest {

    @Test
    void copiedMentionsAreLeftOutAndPastedDocumentsKeepTheirOwnDate() {
        OpenSearchClient client = mock(OpenSearchClient.class);
        Indices indices = mock(Indices.class);
        when(indices.mentions()).thenReturn("mentions");
        when(indices.medications()).thenReturn("medications");
        NoteDocument note = new NoteDocument("1", "1:N20", "N20", "P1", LocalDate.of(2022, 6, 1), "Attachment", "", "job",
                "DONE", null, null, null, null, null);
        MedicationMention m = new MedicationMention("clozapine", "Clozapine", "ANTIPSYCHOTIC", "clozapine", 0, 9, "", 0, 0,
                null, null, null, null, null, null, null, null, null, null, List.of(), 0.9, "rules");
        List<MentionDocument> stored = List.of(
                MentionDocument.of(note, 0, m, Instant.now()),                                                // its own
                MentionDocument.of(note, 1, m, Instant.now(), new CopyOrigin("1:N9", LocalDate.of(2019, 3, 1))),  // copied
                MentionDocument.of(note, 2, m, Instant.now(), new CopyOrigin(null, LocalDate.of(2015, 3, 14)))); // pasted
        ObjectMapper om = new ObjectMapper();
        doAnswer(inv -> {
            Consumer<JsonNode> each = inv.getArgument(5);
            if ("mentions".equals(inv.getArgument(0))) {
                for (MentionDocument d : stored) each.accept(om.createObjectNode().set("_source", om.createObjectNode().put("i", stored.indexOf(d))));
            }
            return null;
        }).when(client).scan(any(), any(), any(), any(), anyInt(), any());
        when(client.convert(any(), eq(MentionDocument.class))).thenAnswer(inv -> stored.get(((JsonNode) inv.getArgument(0)).path("i").asInt()));

        ProjectDataRepository data = new ProjectDataRepository(client, indices, mock(CopyDetector.class));
        List<MedicationObservation> obs = data.observations("1",
                List.of(new OntologyConcept("clozapine", "Clozapine", "ANTIPSYCHOTIC", null, null, List.of())), null);

        assertThat(obs).extracting(MedicationObservation::date)
                .containsExactlyInAnyOrder(LocalDate.of(2022, 6, 1), LocalDate.of(2015, 3, 14));
    }
}
