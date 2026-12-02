package uk.ac.kcl.medtraj.api.datasource;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Guard rails for database imports: which JDBC URLs may be registered, and which SQL may be
 * run. Imports are read-only; the database account used should itself be read-only too.
 */
public final class JdbcPolicy {

    /** Supported databases: SQL Server (CRIS), PostgreSQL, MySQL/MariaDB and Oracle. */
    static final List<String> ALLOWED_PREFIXES = List.of(
            "jdbc:sqlserver:", "jdbc:postgresql:", "jdbc:mariadb:", "jdbc:mysql:", "jdbc:oracle:");

    /** URL options that can read server files, deserialise objects or load classes. */
    private static final List<String> BLOCKED_OPTIONS = List.of(
            "init=", "runscript", "allowloadlocalinfile", "allowurlinlocalinfile", "allowlocalinfile",
            "autodeserialize", "socketfactory", "sslfactory", "sslhostnameverifier", "sslpasswordcallback",
            "authenticationpluginclassname", "loggerfile", "loggerlevel", "propertiesfile", "queryinterceptors",
            "statementinterceptors", "exceptioninterceptors", "connectionlifecycleinterceptors");

    private static final Pattern LINE_COMMENT = Pattern.compile("--[^\\n]*");
    private static final Pattern BLOCK_COMMENT = Pattern.compile("/\\*.*?\\*/", Pattern.DOTALL);
    private static final Pattern STRING_LITERAL = Pattern.compile("'(?:[^']|'')*'");
    private static final Pattern WRITE_KEYWORDS = Pattern.compile(
            "\\b(insert|update|delete|merge|drop|alter|create|truncate|grant|revoke|exec|execute|call|into|"
                    + "bulk|openrowset|opendatasource|xp_\\w+|sp_\\w+|copy|lock)\\b", Pattern.CASE_INSENSITIVE);

    private JdbcPolicy() {
    }

    public static void checkUrl(String url, boolean allowH2) {
        if (url == null || url.isBlank()) throw new IllegalArgumentException("JDBC URL is required");
        String u = url.trim().toLowerCase(Locale.ROOT);
        boolean allowed = ALLOWED_PREFIXES.stream().anyMatch(u::startsWith) || (allowH2 && u.startsWith("jdbc:h2:"));
        if (!allowed) {
            throw new IllegalArgumentException("Unsupported database. Use a JDBC URL starting with one of "
                    + String.join(", ", ALLOWED_PREFIXES));
        }
        for (String option : BLOCKED_OPTIONS) {
            if (u.contains(option)) {
                throw new IllegalArgumentException("The connection option '" + option.replace("=", "")
                        + "' is not allowed for security reasons");
            }
        }
    }

    /**
     * Accepts a single read-only SELECT (optionally starting with WITH). Rejects multiple
     * statements and data-changing keywords outside string literals.
     */
    public static String checkQuery(String sql) {
        if (sql == null || sql.isBlank()) throw new IllegalArgumentException("A SQL query is required");
        String stripped = BLOCK_COMMENT.matcher(sql).replaceAll(" ");
        stripped = LINE_COMMENT.matcher(stripped).replaceAll(" ");
        String noStrings = STRING_LITERAL.matcher(stripped).replaceAll("''").trim();
        while (noStrings.endsWith(";")) noStrings = noStrings.substring(0, noStrings.length() - 1).trim();
        String lower = noStrings.toLowerCase(Locale.ROOT);
        if (!(lower.startsWith("select") || lower.startsWith("with"))) {
            throw new IllegalArgumentException("Only SELECT queries are allowed");
        }
        if (noStrings.contains(";")) throw new IllegalArgumentException("Only a single statement is allowed");
        var m = WRITE_KEYWORDS.matcher(noStrings);
        if (m.find()) {
            throw new IllegalArgumentException("The keyword '" + m.group(1).toUpperCase(Locale.ROOT)
                    + "' is not allowed in an import query");
        }
        // Run the query as written, minus a trailing semicolon (drivers reject it).
        String q = sql.trim();
        while (q.endsWith(";")) q = q.substring(0, q.length() - 1).trim();
        return q;
    }
}
