package uk.ac.kcl.medtraj.extraction;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Import;
import uk.ac.kcl.medtraj.common.CommonConfiguration;

@SpringBootApplication
@Import(CommonConfiguration.class)
@EnableConfigurationProperties(ExtractionProperties.class)
public class ExtractionApplication {

    public static void main(String[] args) {
        SpringApplication.run(ExtractionApplication.class, args);
    }
}
