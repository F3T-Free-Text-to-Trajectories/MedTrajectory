package uk.ac.kcl.medtraj.api.ontology;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import uk.ac.kcl.medtraj.core.model.OntologyConcept;
import uk.ac.kcl.medtraj.core.nlp.ConceptMatcher;

import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicReference;

/** Administration of the shared medication ontology. */
@Slf4j
@Service
@RequiredArgsConstructor
public class OntologyService {

    private final MedicationConceptRepository repository;
    private final ObjectMapper mapper;

    /** Cached matcher over all active concepts, used to normalise structured medication records. */
    private final AtomicReference<ConceptMatcher> fullMatcher = new AtomicReference<>();

    public record ConceptDto(String id, String name, String drugClass, String subClass, String atcCode,
                             List<String> synonyms, boolean active) {
        static ConceptDto of(MedicationConcept c) {
            return new ConceptDto(c.getId(), c.getName(), c.getDrugClass(), c.getSubClass(), c.getAtcCode(),
                    List.copyOf(c.getSynonyms()), c.isActive());
        }
    }

    public record ConceptRequest(@Pattern(regexp = "[a-z0-9_-]{2,100}") String id,
                                 @NotBlank @Size(max = 200) String name,
                                 @NotBlank @Size(max = 50) String drugClass,
                                 @Size(max = 100) String subClass,
                                 @Size(max = 20) String atcCode,
                                 List<@NotBlank @Size(max = 200) String> synonyms,
                                 Boolean active) {
    }

    @Transactional(readOnly = true)
    public List<ConceptDto> list() {
        return repository.findAllByOrderByDrugClassAscNameAsc().stream().map(ConceptDto::of).toList();
    }

    @Transactional
    public ConceptDto create(ConceptRequest r) {
        String id = r.id() != null && !r.id().isBlank() ? r.id() : slug(r.name());
        if (repository.existsById(id)) throw new ResponseStatusException(HttpStatus.CONFLICT, "Concept " + id + " exists");
        MedicationConcept c = new MedicationConcept();
        c.setId(id);
        apply(c, r);
        ConceptDto dto = ConceptDto.of(repository.save(c));
        fullMatcher.set(null);
        return dto;
    }

    @Transactional
    public ConceptDto update(String id, ConceptRequest r) {
        MedicationConcept c = repository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown concept"));
        apply(c, r);
        fullMatcher.set(null);
        return ConceptDto.of(c);
    }

    private void apply(MedicationConcept c, ConceptRequest r) {
        c.setName(r.name().trim());
        c.setDrugClass(r.drugClass().trim().toUpperCase(Locale.ROOT));
        c.setSubClass(r.subClass());
        c.setAtcCode(r.atcCode());
        c.setSynonyms(new ArrayList<>(r.synonyms() == null ? List.of()
                : r.synonyms().stream().map(String::trim).filter(s -> !s.isEmpty()).distinct().toList()));
        if (r.active() != null) c.setActive(r.active());
        c.setUpdatedAt(Instant.now());
    }

    static String slug(String name) {
        return name.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("(^-|-$)", "");
    }

    /** Matcher over every active concept (cached; invalidated on edits). */
    @Transactional(readOnly = true)
    public ConceptMatcher fullMatcher() {
        ConceptMatcher m = fullMatcher.get();
        if (m == null) {
            m = new ConceptMatcher(repository.findByActiveTrue().stream().map(MedicationConcept::toCore).toList());
            fullMatcher.set(m);
        }
        return m;
    }

    /** Loads the bundled psychotropic ontology when the concept table is empty. */
    @Transactional
    public int seedIfEmpty() throws IOException {
        if (repository.count() > 0) return 0;
        try (InputStream in = new ClassPathResource("ontology/psychotropics.json").getInputStream()) {
            List<OntologyConcept> concepts = mapper.readValue(in, new TypeReference<List<OntologyConcept>>() {
            });
            for (OntologyConcept oc : concepts) {
                MedicationConcept c = new MedicationConcept();
                c.setId(oc.id());
                c.setName(oc.name());
                c.setDrugClass(oc.drugClass());
                c.setSubClass(oc.subClass());
                c.setAtcCode(oc.atcCode());
                c.setSynonyms(new ArrayList<>(oc.synonyms()));
                repository.save(c);
            }
            log.info("Seeded medication ontology with {} concepts", concepts.size());
            fullMatcher.set(null);
            return concepts.size();
        }
    }
}
