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
    private DatabaseImport databaseImport = new DatabaseImport();
    private Extraction extraction = new Extraction();

    /** The extraction service's defaults, shown to project owners choosing an extraction type. */
    @Data
    public static class Extraction {
        private String defaultMode = "MEDSPACY";
        private String defaultHybridBase = "RULES";
        /** LLM_MODEL: the deployment's model, shown for information. */
        private String model = "";
    }

    @Data
    public static class Security {
        /** HMAC secret for signing access tokens (at least 32 bytes). */
        private String jwtSecret;
        private Duration tokenTtl = Duration.ofHours(8);
        /** Shared secret that internal services present in the X-Service-Token header. */
        private String serviceToken;
        /** Key for encrypting stored database passwords; falls back to the JWT secret when unset. */
        private String datasourceKey;
        /** Whether people can request an account from the sign-in page (an administrator approves each one). */
        private boolean selfRegistration = true;
        /** Account requests one network address may send per hour. */
        private int registrationsPerHour = 5;
        /** Pending requests at most; beyond this new requests are refused until administrators decide some. */
        private int maxPendingRegistrations = 200;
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
        /** Largest CSV an upload may unpack to: a .zip or .csv.gz upload is unpacked on arrival. */
        private long maxUnpackedMb = 8192;
    }

    @Data
    public static class DatabaseImport {
        /** Allow H2 connections (testing and demos only: H2 URLs can run code on the server). */
        private boolean allowH2 = false;
        /** Maximum time a single import query may run. */
        private int queryTimeoutSeconds = 1800;
        /** Rows fetched per round trip when streaming results. */
        private int fetchSize = 500;
        /** Rows returned by a preview. */
        private int previewRows = 20;
    }
}
