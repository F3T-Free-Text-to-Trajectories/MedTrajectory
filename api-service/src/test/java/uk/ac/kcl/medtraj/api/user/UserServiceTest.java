package uk.ac.kcl.medtraj.api.user;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Administrators correcting a user's display name and email. */
@DataJpaTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:users;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.jpa.hibernate.ddl-auto=create-drop"})
class UserServiceTest {

    @org.springframework.context.annotation.Configuration
    @org.springframework.boot.autoconfigure.EnableAutoConfiguration
    @org.springframework.boot.autoconfigure.domain.EntityScan(basePackageClasses = AppUser.class)
    @org.springframework.data.jpa.repository.config.EnableJpaRepositories(basePackageClasses = AppUserRepository.class)
    static class Config {
    }

    @Autowired AppUserRepository users;
    @Autowired RegistrationRequestRepository registrations;

    UserService service;
    AppUser admin, ada;

    @BeforeEach
    void setUp() {
        BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(4);
        service = new UserService(users, encoder, registrations);
        admin = users.save(user("admin", "admin@example.org"));
        ada = users.save(user("ada", "ada@example.org"));
        RegistrationRequest pending = new RegistrationRequest();
        pending.setUsername("bob");
        pending.setEmail("bob@example.org");
        pending.setPasswordHash(encoder.encode("Secret-pass1"));
        registrations.save(pending);
    }

    private static AppUser user(String username, String email) {
        AppUser u = new AppUser();
        u.setUsername(username);
        u.setDisplayName(username);
        u.setEmail(email);
        u.setPasswordHash("x");
        return u;
    }

    private static UserDtos.UpdateUserRequest details(String displayName, String email) {
        return new UserDtos.UpdateUserRequest(displayName, email, null, null, null, null);
    }

    @Test
    void anAdministratorCorrectsTheDisplayNameAndEmailAndTheChangeIsDescribed() {
        UserService.Updated r = service.updateWithChanges(ada.getId(), details("  Ada   Lovelace ", " Ada.L@Example.org "), admin);
        assertThat(r.user().displayName()).isEqualTo("Ada Lovelace");
        assertThat(r.user().email()).isEqualTo("ada.l@example.org");
        assertThat(r.changes()).isEqualTo("display name \"ada\" -> \"Ada Lovelace\"; email ada@example.org -> ada.l@example.org");
        // the same values again: nothing changed
        assertThat(service.updateWithChanges(ada.getId(), details("Ada Lovelace", "ada.l@example.org"), admin).changes()).isEmpty();
    }

    @Test
    void aBlankDisplayNameShowsTheUsernameAndABlankEmailRemovesIt() {
        UserService.Updated r = service.updateWithChanges(ada.getId(), details(" ", ""), admin);
        assertThat(r.user().displayName()).isEqualTo("ada");
        assertThat(r.user().email()).isNull();
    }

    @Test
    void anEmailBelongsToOneAccount() {
        assertThatThrownBy(() -> service.updateWithChanges(ada.getId(), details(null, "ADMIN@example.org"), admin))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("already uses admin@example.org");
        assertThatThrownBy(() -> service.updateWithChanges(ada.getId(), details(null, "bob@example.org"), admin))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("pending account request");
        assertThatThrownBy(() -> service.create(new UserDtos.CreateUserRequest("cara", "Cara", "Ada@example.org", "Secret-pass1", false, false)))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("already uses ada@example.org");
    }
}
