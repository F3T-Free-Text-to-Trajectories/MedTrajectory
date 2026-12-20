package uk.ac.kcl.medtraj.api.user;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/**
 * Someone asking for an account from the sign-in page. It cannot sign in until an administrator approves it, which
 * creates the user with the password the requester chose (stored only as a hash).
 */
@Entity
@Table(name = "registration_request", indexes = {
        @Index(name = "idx_registration_status", columnList = "status"),
        @Index(name = "idx_registration_username", columnList = "username")})
@Getter
@Setter
@NoArgsConstructor
public class RegistrationRequest {

    public enum Status { PENDING, APPROVED, REJECTED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 100)
    private String username;

    @Column(length = 200)
    private String displayName;

    @Column(nullable = false, length = 200)
    private String email;

    /** The requester's note to the administrators. */
    @Column(length = 1000)
    private String note;

    @Column(nullable = false)
    private String passwordHash;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private Status status = Status.PENDING;

    private Instant createdAt = Instant.now();

    @Column(length = 100)
    private String decidedBy;

    private Instant decidedAt;

    /** Why a request was declined; shown to the requester when they next try to sign in. */
    @Column(length = 500)
    private String reason;

    /** The user an approval created. */
    private Long userId;
}
