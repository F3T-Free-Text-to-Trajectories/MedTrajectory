package uk.ac.kcl.medtraj.api.vocabulary;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import uk.ac.kcl.medtraj.api.dictionary.DictionaryRelease;
import uk.ac.kcl.medtraj.api.dictionary.DictionaryReleaseRepository;
import uk.ac.kcl.medtraj.api.dictionary.ReleaseSnapshot;
import uk.ac.kcl.medtraj.common.search.DocumentStore;
import uk.ac.kcl.medtraj.common.search.Queries;

/** Usage from the mentions index (all projects) and the stored dictionary releases. */
@Component
@RequiredArgsConstructor
class SearchVocabularyUsage implements VocabularyUsage {

    private final DocumentStore store;
    private final DictionaryReleaseRepository releases;
    private final ObjectMapper json;

    @Override
    public long mentions(String label) {
        return store.countMentions(Queries.termClause("sideEffects.name", label));
    }

    @Override
    public boolean inRelease(String conceptId) {
        for (DictionaryRelease r : releases.findAll()) {
            try {
                ReleaseSnapshot s = json.readValue(r.getSnapshot(), ReleaseSnapshot.class);
                if (s.concepts().stream().anyMatch(c -> c.id().equals(conceptId))) return true;
            } catch (Exception e) {
                return true;            // unreadable: assume it is there, which only makes the check stricter
            }
        }
        return false;
    }
}
