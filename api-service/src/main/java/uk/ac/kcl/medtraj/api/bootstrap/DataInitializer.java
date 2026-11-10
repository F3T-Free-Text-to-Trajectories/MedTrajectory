package uk.ac.kcl.medtraj.api.bootstrap;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.ClassPathResource;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import uk.ac.kcl.medtraj.api.config.ApiProperties;
import uk.ac.kcl.medtraj.api.ingest.IngestService;
import uk.ac.kcl.medtraj.api.ontology.MedicationConcept;
import uk.ac.kcl.medtraj.api.ontology.MedicationConceptRepository;
import uk.ac.kcl.medtraj.api.ontology.OntologyService;
import uk.ac.kcl.medtraj.api.project.ProjectDtos;
import uk.ac.kcl.medtraj.api.project.ProjectRepository;
import uk.ac.kcl.medtraj.api.project.ProjectRole;
import uk.ac.kcl.medtraj.api.project.ProjectService;
import uk.ac.kcl.medtraj.api.user.AppUser;
import uk.ac.kcl.medtraj.api.user.AppUserRepository;
import uk.ac.kcl.medtraj.core.model.DrugClasses;

import java.io.InputStream;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.Set;

/**
 * First-start bootstrap: seeds the medication ontology, creates the initial administrator
 * and (optionally) a demo project loaded with the synthetic example dataset.
 */
@Slf4j
@Component
@Order(10)
@RequiredArgsConstructor
public class DataInitializer implements ApplicationRunner {

    public static final String DEMO_PROJECT = "Demo: synthetic psychosis cohort";

    private final ApiProperties props;
    private final OntologyService ontology;
    private final MedicationConceptRepository concepts;
    private final AppUserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final ProjectRepository projectRepository;
    private final ProjectService projects;
    private final IngestService ingest;

    @Override
    public void run(ApplicationArguments args) throws Exception {
        ontology.seedIfEmpty();
        AppUser admin = ensureAdmin();
        if (props.getBootstrap().isDemoEnabled() && !projectRepository.existsByNameIgnoreCase(DEMO_PROJECT)) {
            createDemo(admin);
        }
    }

    private AppUser ensureAdmin() {
        String username = props.getBootstrap().getAdminUsername();
        return users.findByUsernameIgnoreCase(username).orElseGet(() -> {
            String password = props.getBootstrap().getAdminPassword();
            if (password == null || password.isBlank()) {
                password = randomPassword();
                log.warn("No admin password configured; generated one-time password for '{}': {}", username, password);
            }
            AppUser u = new AppUser();
            u.setUsername(username);
            u.setDisplayName("Administrator");
            u.setAdmin(true);
            u.setPasswordHash(passwordEncoder.encode(password));
            log.info("Created administrator account '{}'", username);
            return users.save(u);
        });
    }

    private void createDemo(AppUser admin) throws Exception {
        log.info("Creating demo project with the synthetic example dataset");
        var project = projects.create(new ProjectDtos.CreateProjectRequest(DEMO_PROJECT,
                "Fully synthetic, privacy-preserving example data (80 simulated patients) for demonstrating the tool. "
                        + "No real patient records."), admin);
        Set<String> classes = Set.of(DrugClasses.ANTIPSYCHOTIC, DrugClasses.ANTIDEPRESSANT,
                DrugClasses.MOOD_STABILISER, DrugClasses.ANTICHOLINERGIC);
        List<String> scope = concepts.findByActiveTrue().stream()
                .filter(c -> classes.contains(c.getDrugClass()) || c.getId().equals("lorazepam"))
                .map(MedicationConcept::getId).toList();
        projects.setScope(project.id(), scope);
        var s = project.settings();
        projects.updateSettings(project.id(), new ProjectDtos.SettingsDto(s.maxGapDays(), s.graceDays(),
                s.polypharmacyMinOverlapDays(), s.psychotropicThreshold(), s.switchWindowDays(), s.minTrialsForTrs(), 5));

        String demoPassword = props.getBootstrap().getDemoUserPassword();
        if (demoPassword != null && !demoPassword.isBlank()) {
            projects.setMember(project.id(), demoUser("analyst", "Demo Analyst", demoPassword).getId(), ProjectRole.ANALYST);
            projects.setMember(project.id(), demoUser("viewer", "Demo Viewer", demoPassword).getId(), ProjectRole.VIEWER);
        }

        try (InputStream notes = new ClassPathResource("demo/notes.csv").getInputStream();
             InputStream meds = new ClassPathResource("demo/medications.csv").getInputStream()) {
            ingest.startMedications(project.id(), meds, "medications.csv (synthetic)", admin.getUsername());
            ingest.startNotes(project.id(), notes, "notes.csv (synthetic)", admin.getUsername());
        }
    }

    private AppUser demoUser(String username, String displayName, String password) {
        return users.findByUsernameIgnoreCase(username).orElseGet(() -> {
            AppUser u = new AppUser();
            u.setUsername(username);
            u.setDisplayName(displayName);
            u.setPasswordHash(passwordEncoder.encode(password));
            return users.save(u);
        });
    }

    private static String randomPassword() {
        byte[] b = new byte[12];
        new SecureRandom().nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }
}
