package uk.ac.kcl.medtraj.api.vocabulary;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import uk.ac.kcl.medtraj.api.audit.AuditService;
import uk.ac.kcl.medtraj.api.security.CurrentUserService;

/**
 * The side-effect and response vocabulary (docs/EDITABLE-CONCEPTS.md). Anyone signed in can read it; administrators
 * change it, system-wide. Every change is audited and returns the whole vocabulary.
 */
@RestController
@RequestMapping("/api/vocabulary")
@RequiredArgsConstructor
public class VocabularyController {

    private final VocabularyService vocabulary;
    private final VocabularyAdminService admin;
    private final AuditService audit;
    private final CurrentUserService currentUser;

    public record PhraseRequest(String text) {
    }

    public record ActiveRequest(boolean active) {
    }

    @GetMapping
    public VocabularyService.VocabularyDto list() {
        return vocabulary.list();
    }

    @PostMapping("/side-effects")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('ADMIN')")
    public VocabularyService.VocabularyDto addSideEffect(@RequestBody VocabularyAdminService.NewSideEffect r) {
        return done("VOCABULARY_SIDE_EFFECT_ADDED", admin.addSideEffect(r, currentUser.username()));
    }

    @PutMapping("/concepts/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public VocabularyService.VocabularyDto update(@PathVariable String id, @RequestBody VocabularyAdminService.ConceptChange r) {
        return done("VOCABULARY_CONCEPT_UPDATED", admin.updateConcept(id, r, currentUser.username()));
    }

    @PutMapping("/concepts/{id}/active")
    @PreAuthorize("hasRole('ADMIN')")
    public VocabularyService.VocabularyDto setActive(@PathVariable String id, @RequestBody ActiveRequest r) {
        return done(r.active() ? "VOCABULARY_CONCEPT_REACTIVATED" : "VOCABULARY_CONCEPT_DEACTIVATED",
                admin.setConceptActive(id, r.active(), currentUser.username()));
    }

    @DeleteMapping("/concepts/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public VocabularyService.VocabularyDto delete(@PathVariable String id) {
        return done("VOCABULARY_CONCEPT_DELETED", admin.deleteConcept(id, currentUser.username()));
    }

    @PostMapping("/concepts/{id}/phrases")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('ADMIN')")
    public VocabularyService.VocabularyDto addPhrase(@PathVariable String id, @RequestBody PhraseRequest r) {
        return done("VOCABULARY_PHRASE_ADDED", admin.addPhrase(id, r.text(), currentUser.username()));
    }

    @PutMapping("/phrases/{id}/active")
    @PreAuthorize("hasRole('ADMIN')")
    public VocabularyService.VocabularyDto setPhraseActive(@PathVariable long id, @RequestBody ActiveRequest r) {
        return done(r.active() ? "VOCABULARY_PHRASE_ON" : "VOCABULARY_PHRASE_OFF",
                admin.setPhraseActive(id, r.active(), currentUser.username()));
    }

    @DeleteMapping("/phrases/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public VocabularyService.VocabularyDto deletePhrase(@PathVariable long id) {
        return done("VOCABULARY_PHRASE_REMOVED", admin.deletePhrase(id, currentUser.username()));
    }

    private VocabularyService.VocabularyDto done(String action, String detail) {
        audit.record(currentUser.username(), null, action, detail.length() > 1000 ? detail.substring(0, 997) + "..." : detail);
        return vocabulary.list();
    }
}
