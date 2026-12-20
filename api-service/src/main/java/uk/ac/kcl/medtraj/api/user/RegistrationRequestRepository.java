package uk.ac.kcl.medtraj.api.user;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface RegistrationRequestRepository extends JpaRepository<RegistrationRequest, Long> {

    boolean existsByUsernameIgnoreCaseAndStatus(String username, RegistrationRequest.Status status);

    boolean existsByEmailIgnoreCaseAndStatus(String email, RegistrationRequest.Status status);

    long countByStatus(RegistrationRequest.Status status);

    List<RegistrationRequest> findByStatusOrderByCreatedAtAsc(RegistrationRequest.Status status);

    List<RegistrationRequest> findTop100ByStatusNotOrderByDecidedAtDesc(RegistrationRequest.Status status);

    Optional<RegistrationRequest> findFirstByUsernameIgnoreCaseOrderByCreatedAtDesc(String username);
}
