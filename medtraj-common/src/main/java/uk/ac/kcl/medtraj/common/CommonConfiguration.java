package uk.ac.kcl.medtraj.common;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import uk.ac.kcl.medtraj.common.search.OpenSearchProperties;

/** Imported by both services; registers the shared OpenSearch store and pipeline helpers. */
@Configuration
@ComponentScan(basePackages = "uk.ac.kcl.medtraj.common")
@EnableConfigurationProperties({OpenSearchProperties.class, uk.ac.kcl.medtraj.common.copies.CopyDetectionProperties.class})
public class CommonConfiguration {
}
