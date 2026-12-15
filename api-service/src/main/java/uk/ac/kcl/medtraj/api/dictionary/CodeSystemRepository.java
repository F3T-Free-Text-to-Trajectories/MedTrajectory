package uk.ac.kcl.medtraj.api.dictionary;

import org.springframework.data.jpa.repository.JpaRepository;

public interface CodeSystemRepository extends JpaRepository<CodeSystemEntry, String> {
}
