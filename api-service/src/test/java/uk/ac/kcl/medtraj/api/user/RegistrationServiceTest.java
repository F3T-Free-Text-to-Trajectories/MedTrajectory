package uk.ac.kcl.medtraj.api.user;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.web.server.ResponseStatusException;
import uk.ac.kcl.medtraj.api.config.ApiProperties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DataJpaTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:registration;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.jpa.hibernate.ddl-auto=create-drop"})
class RegistrationServiceTest {

    @org.springframework.context.annotation.Configuration
    @org.springframework.boot.autoconfigure.EnableAutoConfiguration
    @org.springframework.boot.autoconfigure.domain.EntityScan(basePackageClasses = AppUser.class)
    @org.springframework.data.jpa.repository.config.EnableJpaRepositories(basePackageClasses = AppUserRepository.class)
    static class Config {
    }

    @Autowired RegistrationRequestRepository requests;
    @Autowired AppUserRepository users;

    final ApiProperties props = new ApiProperties();
    final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(4);
    RegistrationService service;

    @BeforeEach
    void setUp() {
        service = new RegistrationService(requests, users, encoder, props);
        AppUser existing = new AppUser();
        existing.setUsername("admin");
        existing.setEmail("admin@example.org");
        existing.setPasswordHash(encoder.encode("AdminPass123!"));
        existing.setAdmin(true);
        users.save(existing);
    }

    private static RegistrationService.RegisterRequest req(String username, String email) {
        return new RegistrationService.RegisterRequest(username, "Dr Ada", email, "Secret-pass1", "F3T team; need the clozapine project");
    }

    @Test
    void aRequestWaitsForApprovalAndThenSignsInWithItsOwnPassword() {
        RegistrationRequest r = service.register(req("ada", "Ada@Example.org "), "10.0.0.1");
        assertThat(r.getStatus()).isEqualTo(RegistrationRequest.Status.PENDING);
        assertThat(r.getEmail()).isEqualTo("ada@example.org");
        assertThat(r.getNote()).contains("clozapine");
        assertThat(r.getPasswordHash()).doesNotContain("Secret");
        assertThat(service.pendingCount()).isEqualTo(1);
        assertThat(service.signInMessage("ada", "Secret-pass1")).hasValue("Your account request is awaiting approval by an administrator");
        assertThat(service.signInMessage("ada", "wrong-password")).isEmpty();        // nothing revealed

        service.approve(r.getId(), new RegistrationService.ApproveRequest(false, true), "admin");
        AppUser u = users.findByUsernameIgnoreCase("ada").orElseThrow();
        assertThat(encoder.matches("Secret-pass1", u.getPasswordHash())).isTrue();
        assertThat(u.isAdmin()).isFalse();
        assertThat(u.isMappingReviewer()).isTrue();
        assertThat(u.getEmail()).isEqualTo("ada@example.org");
        assertThat(service.signInMessage("ada", "Secret-pass1")).isEmpty();          // a user now: normal sign-in
        assertThatThrownBy(() -> service.approve(r.getId(), null, "admin")).hasMessageContaining("already approved");
    }

    @Test
    void aDeclinedRequestSaysSoWithTheReasonAndTheUsernameCanBeRequestedAgain() {
        RegistrationRequest r = service.register(req("bob", "bob@example.org"), "10.0.0.2");
        service.reject(r.getId(), new RegistrationService.RejectRequest("Please use your KCL address"), "admin");
        assertThat(service.signInMessage("bob", "Secret-pass1")).hasValue("Your account request was not approved: Please use your KCL address");
        assertThat(users.existsByUsernameIgnoreCase("bob")).isFalse();
        service.register(req("bob", "bob@kcl.ac.uk"), "10.0.0.2");
        assertThat(service.signInMessage("bob", "Secret-pass1")).hasValue("Your account request is awaiting approval by an administrator");
    }

    @Test
    void usernamesAndEmailsAreUniqueAcrossUsersAndPendingRequests() {
        service.register(req("cara", "cara@example.org"), "10.0.0.3");
        assertRefused(() -> service.register(req("ADMIN", "x@example.org"), "10.0.0.4"), "username is taken");
        assertRefused(() -> service.register(req("Cara", "y@example.org"), "10.0.0.4"), "username is taken");
        assertRefused(() -> service.register(req("dan", "ADMIN@example.org"), "10.0.0.4"), "already uses that email");
        assertRefused(() -> service.register(req("dan", "cara@example.org"), "10.0.0.4"), "already uses that email");
    }

    @Test
    void oneAddressCanSendFiveAnHourAndTheFeatureCanBeSwitchedOff() {
        for (int i = 0; i < 5; i++) service.register(req("u" + i, "u" + i + "@example.org"), "10.9.9.9");
        assertRefused(() -> service.register(req("u5", "u5@example.org"), "10.9.9.9"), "try again in an hour");
        service.register(req("u6", "u6@example.org"), "10.9.9.10");             // another address is fine

        props.getSecurity().setSelfRegistration(false);
        assertThatThrownBy(() -> service.register(req("u7", "u7@example.org"), "10.1.1.1"))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("404");
    }

    private static void assertRefused(Runnable r, String message) {
        assertThatThrownBy(r::run).isInstanceOf(ResponseStatusException.class).hasMessageContaining(message);
    }
}
