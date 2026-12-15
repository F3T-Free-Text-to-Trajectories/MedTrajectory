package uk.ac.kcl.medtraj.core.model;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Keeps the concept dictionary and the code in step. Side-effect and outcome concepts are generated from the lexicon
 * and the enums; their IDs are stored and exported, so they must never change. {@code concept-ids.txt} lists every
 * ID: a new lexicon label or enum value must be added to it deliberately, and a renamed or removed one fails here
 * (deprecate the old concept instead, see docs/CONCEPT-DICTIONARY.md).
 */
class ConceptIdsTest {

    @Test
    void generatedIdsMatchTheCommittedList() throws IOException {
        List<String> committed;
        try (InputStream in = getClass().getResourceAsStream("/concept-ids.txt")) {
            committed = new String(in.readAllBytes(), StandardCharsets.UTF_8).lines()
                    .map(String::trim).filter(s -> !s.isEmpty() && !s.startsWith("#")).toList();
        }
        List<String> generated = ConceptIds.generated().stream().map(g -> g.kind() + " " + g.id()).toList();
        List<String> missing = committed.stream().filter(id -> !generated.contains(id)).toList();
        assertTrue(missing.isEmpty(), "concept IDs missing (was a side-effect label or an enum value renamed or removed? "
                + "deprecate the concept instead): " + missing);
        List<String> added = generated.stream().filter(id -> !committed.contains(id)).toList();
        assertTrue(added.isEmpty(), "new side-effect label or enum value: add its concept ID to concept-ids.txt: " + added);
    }

    @Test
    void idsAreUnique() {
        Set<String> seen = new HashSet<>();
        for (ConceptIds.Generated g : ConceptIds.generated()) assertTrue(seen.add(g.id()), g.id());
    }

    @Test
    void storedNamesResolveToConcepts() {
        assertEquals("dizziness_hypotension", ConceptIds.sideEffectOrNull("Dizziness / hypotension"));
        assertEquals("hypersalivation", ConceptIds.sideEffectOrNull("Hypersalivation"));
        assertNull(ConceptIds.sideEffectOrNull("Other: night sweats"));
        assertEquals("after_stop:side_effect_resolved",
                ConceptIds.outcome(ConceptIds.ValueSet.AFTER_STOP, AfterStopFinding.Kind.SIDE_EFFECT_RESOLVED));
    }
}
