package uk.ac.kcl.medtraj.api.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@Data
@ConfigurationProperties(prefix = "medtraj.api")
public class ApiProperties {

    private Security security = new Security();
    private Bootstrap bootstrap = new Bootstrap();
    private Ingest ingest = new Ingest();

    @Data
    public static class Security {
        /** HMAC secret for signing access tokens (at least 32 bytes). */
        private String jwtSecret;
        private Duration tokenTtl = Duration.ofHours(8);
        /** Shared secret that internal services present in the X-Service-Token header. */
        private String serviceToken;
    }

    @Data
    public static class Bootstrap {
        private String adminUsername = "admin";
        private String adminPassword;
        /** Create a demo project with the synthetic dataset on first start. */
        private boolean demoEnabled = false;
        /** Password for the demo analyst/viewer accounts. */
        private String demoUserPassword;
    }

    @Data
    public static class Ingest {
        private int batchSize = 500;
        /** Maximum invalid rows reported back in the job message. */
        private int maxReportedErrors = 20;
    }
}
