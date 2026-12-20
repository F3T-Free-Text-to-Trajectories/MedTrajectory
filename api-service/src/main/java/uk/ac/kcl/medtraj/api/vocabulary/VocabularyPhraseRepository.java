package uk.ac.kcl.medtraj.api.vocabulary;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface VocabularyPhraseRepository extends JpaRepository<VocabularyPhrase, Long> {

    List<VocabularyPhrase> findAllByOrderByPositionAscIdAsc();
}
