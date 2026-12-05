package uk.ac.kcl.medtraj.api.ingest;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/** The job counters are changed by atomic update statements, from the upload worker and the event listener. */
@DataJpaTest
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:jobs;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.jpa.hibernate.ddl-auto=create-drop"})
class IngestionJobRepositoryTest {

    /** Only the job entity and its repository (the application's own configuration also needs OpenSearch). */
    @org.springframework.context.annotation.Configuration
    @org.springframework.boot.autoconfigure.EnableAutoConfiguration
    @org.springframework.boot.autoconfigure.domain.EntityScan(basePackageClasses = IngestionJob.class)
    @org.springframework.data.jpa.repository.config.EnableJpaRepositories(
            basePackageClasses = IngestionJobRepository.class,
            includeFilters = @org.springframework.context.annotation.ComponentScan.Filter(
                    type = org.springframework.context.annotation.FilterType.ASSIGNABLE_TYPE, classes = IngestionJobRepository.class))
    static class Config {
    }

    @Autowired
    IngestionJobRepository jobs;
    @Autowired
    EntityManager em;

    @Test
    void countersAddUp() {
        IngestionJob j = new IngestionJob();
        j.setProjectId(1L);
        j.setType(IngestionJob.Type.NOTES);
        String id = jobs.saveAndFlush(j).getId();

        jobs.addSubmitted(id, 1000);
        jobs.addSubmitted(id, 250);
        jobs.addCounts(id, 480, 20);
        jobs.addCounts(id, 5, 0);
        jobs.addFailed(id, 2);
        em.clear();

        IngestionJob r = jobs.findById(id).orElseThrow();
        assertThat(r.getSubmitted()).isEqualTo(1250);
        assertThat(r.getProcessed()).isEqualTo(485);
        assertThat(r.getFailed()).isEqualTo(22);
    }
}
