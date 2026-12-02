package uk.ac.kcl.medtraj.api.ingest;

import java.sql.Clob;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.temporal.TemporalAccessor;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Rows streamed from a SQL query over JDBC. Owns the connection, statement and result set
 * and closes all three. Dates and timestamps are rendered in ISO format.
 */
public final class JdbcRowSource implements RowSource {

    private final Connection connection;
    private final Statement statement;
    private final ResultSet rs;
    private final List<String> headers = new ArrayList<>();
    private final Map<String, Integer> index = new HashMap<>();
    private final String description;
    private long row;

    public JdbcRowSource(Connection connection, Statement statement, ResultSet rs, String description) throws SQLException {
        this.connection = connection;
        this.statement = statement;
        this.rs = rs;
        this.description = description;
        ResultSetMetaData md = rs.getMetaData();
        for (int i = 1; i <= md.getColumnCount(); i++) {
            String label = md.getColumnLabel(i);
            if (label == null || label.isBlank()) label = md.getColumnName(i);
            headers.add(label);
            index.putIfAbsent(label.toLowerCase(Locale.ROOT), i);
        }
    }

    @Override
    public List<String> headers() {
        return headers;
    }

    @Override
    public boolean next() throws SQLException {
        boolean more = rs.next();
        if (more) row++;
        return more;
    }

    @Override
    public String get(String column) throws SQLException {
        if (column == null) return "";
        Integer i = index.get(column.toLowerCase(Locale.ROOT));
        if (i == null) return "";
        return render(rs, i);
    }

    static String render(ResultSet rs, int i) throws SQLException {
        Object v = rs.getObject(i);
        if (v == null) return "";
        if (v instanceof Timestamp ts) return ts.toLocalDateTime().toString();
        if (v instanceof java.sql.Date d) return d.toLocalDate().toString();
        if (v instanceof TemporalAccessor) return v.toString();
        if (v instanceof Clob clob) {
            long len = clob.length();
            return len == 0 ? "" : clob.getSubString(1, (int) Math.min(len, Integer.MAX_VALUE)).trim();
        }
        if (v instanceof byte[]) return rs.getString(i) == null ? "" : rs.getString(i).trim();
        return String.valueOf(v).trim();
    }

    @Override
    public long rowNumber() {
        return row;
    }

    @Override
    public String describe() {
        return description;
    }

    @Override
    public void close() throws SQLException {
        try {
            rs.close();
        } finally {
            try {
                statement.close();
            } finally {
                connection.close();
            }
        }
    }
}
