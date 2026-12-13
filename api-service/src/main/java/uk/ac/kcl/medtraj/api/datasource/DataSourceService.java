package uk.ac.kcl.medtraj.api.datasource;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import uk.ac.kcl.medtraj.api.config.ApiProperties;
import uk.ac.kcl.medtraj.api.ingest.CsvSupportAccess;
import uk.ac.kcl.medtraj.api.ingest.JdbcRowSource;
import uk.ac.kcl.medtraj.api.project.Project;
import uk.ac.kcl.medtraj.api.project.ProjectRepository;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

/** Registration of external databases and read-only query execution for imports. */
@Slf4j
@Service
@RequiredArgsConstructor
public class DataSourceService {

    private final ExternalDataSourceRepository repository;
    private final ProjectRepository projects;
    private final SecretCipher cipher;
    private final ApiProperties props;

    public enum Kind { NOTES, MEDICATIONS }

    public record DataSourceDto(Long id, String name, String description, String jdbcUrl, String username,
                                boolean hasPassword, boolean enabled, List<Long> projectIds, String createdBy,
                                Instant createdAt, Instant updatedAt) {
    }

    /** What a project member sees: no URL or credentials. */
    public record DataSourceSummary(Long id, String name, String description) {
    }

    public record DataSourceRequest(@NotBlank @Size(max = 200) String name,
                                    @Size(max = 1000) String description,
                                    @NotBlank @Size(max = 1000) String jdbcUrl,
                                    @Size(max = 200) String username,
                                    /* null keeps the stored password; "" clears it */
                                    @Size(max = 500) String password,
                                    Boolean enabled,
                                    List<Long> projectIds) {
    }

    public record ConnectionTest(boolean ok, String message, String product, long millis) {
    }

    /**
     * @param missing required columns for the chosen kind that the query does not return
     * @param mapping required/optional field -> the column that will be used
     */
    public record Preview(List<String> columns, List<List<String>> rows, Map<String, String> mapping,
                          List<String> missing, List<String> warnings, boolean truncated) {
    }

    // ------------------------------------------------------------------ administration

    @Transactional(readOnly = true)
    public List<DataSourceDto> list() {
        return repository.findAllByOrderByNameAsc().stream().map(this::toDto).toList();
    }

    @Transactional
    public DataSourceDto create(DataSourceRequest r, String user) {
        if (repository.existsByNameIgnoreCase(r.name().trim())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A connection with this name already exists");
        }
        ExternalDataSource d = new ExternalDataSource();
        d.setCreatedBy(user);
        apply(d, r);
        return toDto(repository.save(d));
    }

    @Transactional
    public DataSourceDto update(Long id, DataSourceRequest r) {
        ExternalDataSource d = load(id);
        if (!d.getName().equalsIgnoreCase(r.name().trim()) && repository.existsByNameIgnoreCase(r.name().trim())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A connection with this name already exists");
        }
        apply(d, r);
        return toDto(d);
    }

    @Transactional
    public void delete(Long id) {
        repository.delete(load(id));
    }

    private void apply(ExternalDataSource d, DataSourceRequest r) {
        JdbcPolicy.checkUrl(r.jdbcUrl(), props.getDatabaseImport().isAllowH2());
        d.setName(r.name().trim());
        d.setDescription(r.description());
        d.setJdbcUrl(r.jdbcUrl().trim());
        d.setUsername(r.username() == null || r.username().isBlank() ? null : r.username().trim());
        if (r.password() != null) d.setPasswordEncrypted(r.password().isEmpty() ? null : cipher.encrypt(r.password()));
        if (r.enabled() != null) d.setEnabled(r.enabled());
        if (r.projectIds() != null) {
            List<Project> ps = projects.findAllById(r.projectIds());
            if (ps.size() != new HashSet<>(r.projectIds()).size()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown project in the access list");
            }
            d.getProjects().clear();
            d.getProjects().addAll(ps);
        }
        d.setUpdatedAt(Instant.now());
    }

    @Transactional(readOnly = true)
    public ConnectionTest test(Long id) {
        ExternalDataSource d = load(id);
        long t0 = System.currentTimeMillis();
        try (Connection c = connect(d)) {
            DatabaseMetaData md = c.getMetaData();
            String product = md.getDatabaseProductName() + " " + md.getDatabaseProductVersion();
            boolean valid = c.isValid(10);
            return new ConnectionTest(valid, valid ? "Connected" : "Connection is not valid", product,
                    System.currentTimeMillis() - t0);
        } catch (SQLException e) {
            return new ConnectionTest(false, e.getMessage(), null, System.currentTimeMillis() - t0);
        }
    }

    // ------------------------------------------------------------------ use from projects

    @Transactional(readOnly = true)
    public List<DataSourceSummary> forProject(Long projectId) {
        return repository.findEnabledForProject(projectId).stream()
                .map(d -> new DataSourceSummary(d.getId(), d.getName(), d.getDescription())).toList();
    }

    /** Throws 404 unless the connection exists, is enabled and is granted to the project. */
    @Transactional(readOnly = true)
    public ExternalDataSource requireForProject(Long id, Long projectId) {
        ExternalDataSource d = repository.findById(id).orElse(null);
        if (d == null || !d.isEnabled() || !repository.isGrantedTo(id, projectId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Database connection not available to this project");
        }
        return d;
    }

    /** Runs the query and returns the first rows, plus how its columns map to the expected fields. */
    @Transactional(readOnly = true)
    public Preview preview(Long id, Long projectId, Kind kind, String sql) {
        requireForProject(id, projectId);
        String query = JdbcPolicy.checkQuery(sql);
        int limit = props.getDatabaseImport().getPreviewRows();
        try (JdbcRowSource rows = open(load(id), query, limit + 1)) {
            List<String> columns = rows.headers();
            List<List<String>> out = new ArrayList<>();
            boolean truncated = false;
            while (rows.next()) {
                if (out.size() == limit) {
                    truncated = true;
                    break;
                }
                List<String> r = new ArrayList<>();
                for (String c : columns) {
                    String v = rows.get(c);
                    r.add(v.length() > 300 ? v.substring(0, 300) + "…" : v);
                }
                out.add(r);
            }
            Map<String, String> mapping = new LinkedHashMap<>();
            List<String> missing = new ArrayList<>();
            CsvSupportAccess.fields(kind == Kind.NOTES).forEach((field, spec) -> {
                String col = CsvSupportAccess.column(columns, spec.aliases()).orElse(null);
                if (col != null) mapping.put(field, col);
                else if (spec.required()) missing.add(field);
            });
            List<String> warnings = new ArrayList<>();
            String idField = kind == Kind.NOTES ? "note_id" : "record_id";
            String idCol = mapping.get(idField);
            if (idCol != null) {
                int idx = columns.indexOf(idCol);
                java.util.Set<String> seen = new java.util.HashSet<>();
                for (int i = 0; i < out.size(); i++) {
                    String rowId = out.get(i).get(idx);
                    String problem = CsvSupportAccess.idProblem(rowId, idField);
                    if (problem != null) warnings.add("Row " + (i + 1) + ": " + problem + " (the row will be rejected)");
                    else if (!seen.add(rowId)) warnings.add("Row " + (i + 1) + ": " + idField + " '" + rowId
                            + "' repeats an earlier row (the later row wins)");
                }
            }
            return new Preview(columns, out, mapping, missing, warnings, truncated);
        } catch (SQLException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Query failed: " + e.getMessage());
        }
    }

    /** Opens a streaming, read-only query for an import. The caller closes the returned source. */
    @Transactional(readOnly = true)
    public JdbcRowSource openQuery(Long id, String sql) throws SQLException {
        return open(load(id), JdbcPolicy.checkQuery(sql), 0);
    }

    // ------------------------------------------------------------------ JDBC

    private JdbcRowSource open(ExternalDataSource d, String query, int maxRows) throws SQLException {
        JdbcPolicy.checkUrl(d.getJdbcUrl(), props.getDatabaseImport().isAllowH2());
        Connection c = connect(d);
        try {
            c.setReadOnly(true);
            c.setAutoCommit(false); // lets PostgreSQL stream with a cursor instead of loading everything
            Statement st = c.createStatement(ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_READ_ONLY);
            st.setFetchSize(props.getDatabaseImport().getFetchSize());
            st.setQueryTimeout(props.getDatabaseImport().getQueryTimeoutSeconds());
            if (maxRows > 0) st.setMaxRows(maxRows);
            ResultSet rs = st.executeQuery(query);
            return new JdbcRowSource(c, st, rs, "database connection '" + d.getName() + "'");
        } catch (SQLException | RuntimeException e) {
            try {
                c.close();
            } catch (SQLException ignored) {
                // already failing
            }
            throw e;
        }
    }

    private Connection connect(ExternalDataSource d) throws SQLException {
        Properties p = new Properties();
        if (d.getUsername() != null) p.setProperty("user", d.getUsername());
        if (d.getPasswordEncrypted() != null) p.setProperty("password", cipher.decrypt(d.getPasswordEncrypted()));
        DriverManager.setLoginTimeout(15);
        try {
            return DriverManager.getConnection(d.getJdbcUrl(), p);
        } catch (SQLException e) {
            if (d.getJdbcUrl() != null && d.getJdbcUrl().startsWith("jdbc:oracle:") && e.getMessage() != null
                    && e.getMessage().contains("No suitable driver")) {
                throw new SQLException("The Oracle JDBC driver is not included with MedTrajectory (its licence is not "
                        + "compatible with GPL-3.0). Add it to the API image as described in the README under "
                        + "'Import directly from a database', then try again.", e);
            }
            throw e;
        }
    }

    private ExternalDataSource load(Long id) {
        return repository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown database connection"));
    }

    private DataSourceDto toDto(ExternalDataSource d) {
        return new DataSourceDto(d.getId(), d.getName(), d.getDescription(), d.getJdbcUrl(), d.getUsername(),
                d.getPasswordEncrypted() != null, d.isEnabled(),
                d.getProjects().stream().map(Project::getId).sorted().toList(), d.getCreatedBy(), d.getCreatedAt(),
                d.getUpdatedAt());
    }
}
