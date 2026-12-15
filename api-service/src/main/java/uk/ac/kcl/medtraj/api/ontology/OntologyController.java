package uk.ac.kcl.medtraj.api.ontology;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import uk.ac.kcl.medtraj.api.audit.AuditService;
import uk.ac.kcl.medtraj.api.dictionary.DictionaryService;
import uk.ac.kcl.medtraj.api.ontology.OntologyService.ConceptDto;
import uk.ac.kcl.medtraj.api.ontology.OntologyService.ConceptRequest;
import uk.ac.kcl.medtraj.api.security.CurrentUserService;
import uk.ac.kcl.medtraj.core.model.DrugClasses;

import java.util.List;

@RestController
@RequestMapping("/api/ontology")
@RequiredArgsConstructor
public class OntologyController {

    private final OntologyService ontology;
    private final AuditService audit;
    private final CurrentUserService currentUser;
    private final DictionaryService dictionary;

    @GetMapping
    public List<ConceptDto> list() {
        return ontology.list();
    }

    @GetMapping("/classes")
    public List<String> classes() {
        return DrugClasses.ALL;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('ADMIN')")
    public ConceptDto create(@Valid @RequestBody ConceptRequest request) {
        ConceptDto c = ontology.create(request);
        dictionary.syncConcepts();
        audit.record(currentUser.username(), null, "ONTOLOGY_CREATED", c.id());
        return c;
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public ConceptDto update(@PathVariable String id, @Valid @RequestBody ConceptRequest request) {
        ConceptDto c = ontology.update(id, request);
        dictionary.syncConcepts();
        audit.record(currentUser.username(), null, "ONTOLOGY_UPDATED", c.id());
        return c;
    }
}
