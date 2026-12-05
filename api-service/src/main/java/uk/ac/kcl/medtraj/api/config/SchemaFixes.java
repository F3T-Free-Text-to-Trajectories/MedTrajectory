package uk.ac.kcl.medtraj.api.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.Statement;

/**
 * Small schema corrections that Hibernate's automatic update does not make. Hibernate creates a check constraint
 * listing an enum column's values when it first creates the table, and never updates it, so new job statuses
 * (PAUSED, CANCELLED) would be refused on databases created by an earlier version. Dropping the constraint is
 * harmless: the application only ever writes valid values.
 */
@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
@RequiredArgsConstructor
public class SchemaFixes implements ApplicationRunner {

    private final DataSource dataSource;

    @Override
    public void run(ApplicationArguments args) {
        try (Connection c = dataSource.getConnection(); Statement st = c.createStatement()) {
            if (!c.getMetaData().getDatabaseProductName().toLowerCase().contains("postgres")) return;
            for (String col : new String[]{"status", "phase", "type"}) {
                st.execute("ALTER TABLE IF EXISTS ingestion_job DROP CONSTRAINT IF EXISTS ingestion_job_" + col + "_check");
            }
        } catch (Exception e) {
            log.warn("Could not apply schema fixes: {}", e.getMessage());
        }
    }
}
