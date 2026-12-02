package uk.ac.kcl.medtraj.api.datasource;

import org.junit.jupiter.api.Test;
import uk.ac.kcl.medtraj.api.ingest.CsvSupportAccess;
import uk.ac.kcl.medtraj.api.ingest.JdbcRowSource;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DatabaseImportTest {

    @Test
    void acceptsSupportedDatabasesAndRejectsOthers() {
        JdbcPolicy.checkUrl("jdbc:sqlserver://cris-db:1433;databaseName=SQLCRIS;encrypt=true", false);
        JdbcPolicy.checkUrl("jdbc:postgresql://db:5432/research", false);
        JdbcPolicy.checkUrl("jdbc:mariadb://db:3306/research", false);
        JdbcPolicy.checkUrl("jdbc:oracle:thin:@//db:1521/ORCL", false);
        assertThatThrownBy(() -> JdbcPolicy.checkUrl("jdbc:h2:mem:x", false)).hasMessageContaining("Unsupported");
        JdbcPolicy.checkUrl("jdbc:h2:mem:x", true);
        assertThatThrownBy(() -> JdbcPolicy.checkUrl("jdbc:h2:mem:x;INIT=RUNSCRIPT FROM 'http://evil/x.sql'", true))
                .hasMessageContaining("not allowed");
        assertThatThrownBy(() -> JdbcPolicy.checkUrl("jdbc:mysql://db/x?allowLoadLocalInfile=true", false))
                .hasMessageContaining("not allowed");
        assertThatThrownBy(() -> JdbcPolicy.checkUrl("jdbc:postgresql://db/x?socketFactory=a.B", false))
                .hasMessageContaining("not allowed");
    }

    @Test
    void onlySingleReadOnlySelectsAreAllowed() {
        assertThat(JdbcPolicy.checkQuery("SELECT brcid AS patient_id, viewdate AS date, text FROM notes;"))
                .isEqualTo("SELECT brcid AS patient_id, viewdate AS date, text FROM notes");
        assertThat(JdbcPolicy.checkQuery("-- recent\nWITH r AS (SELECT * FROM n) SELECT * FROM r")).startsWith("--");
        assertThat(JdbcPolicy.checkQuery("SELECT 'please update' AS note, last_updated, created_at FROM t")).isNotBlank();
        assertThatThrownBy(() -> JdbcPolicy.checkQuery("DELETE FROM notes")).hasMessageContaining("Only SELECT");
        assertThatThrownBy(() -> JdbcPolicy.checkQuery("SELECT 1; DROP TABLE notes")).hasMessageContaining("single statement");
        assertThatThrownBy(() -> JdbcPolicy.checkQuery("SELECT * INTO copy FROM notes")).hasMessageContaining("INTO");
        assertThatThrownBy(() -> JdbcPolicy.checkQuery("SELECT * FROM OPENROWSET('x')")).hasMessageContaining("OPENROWSET");
    }

    @Test
    void storedPasswordsRoundTripAndAreNotPlainText() {
        SecretCipher cipher = new SecretCipher("key-material-for-tests");
        String enc = cipher.encrypt("s3cret!");
        assertThat(enc).doesNotContain("s3cret");
        assertThat(cipher.decrypt(enc)).isEqualTo("s3cret!");
        assertThat(cipher.encrypt("s3cret!")).isNotEqualTo(enc); // random IV
        assertThatThrownBy(() -> new SecretCipher("other-key").decrypt(enc)).hasMessageContaining("cannot be decrypted");
    }

    @Test
    void jdbcRowsAreStreamedWithIsoDatesAndCaseInsensitiveColumns() throws Exception {
        Connection c = DriverManager.getConnection("jdbc:h2:mem:importtest;DB_CLOSE_DELAY=-1");
        try (Statement s = c.createStatement()) {
            s.execute("CREATE TABLE notes (brcid VARCHAR(20), viewdate TIMESTAMP, doc_type VARCHAR(50), body CLOB)");
            s.execute("INSERT INTO notes VALUES ('P1', TIMESTAMP '2021-03-04 10:15:00', 'Letter', 'Started olanzapine 10mg.')");
            s.execute("INSERT INTO notes VALUES ('P2', NULL, NULL, 'No date')");
        }
        Statement st = c.createStatement();
        ResultSet rs = st.executeQuery("SELECT brcid AS patient_id, viewdate AS date, doc_type AS note_type, body AS text FROM notes ORDER BY brcid");
        try (JdbcRowSource rows = new JdbcRowSource(c, st, rs, "test db")) {
            assertThat(CsvSupportAccess.column(rows.headers(), CsvSupportAccess.fields(true).get("text").aliases())).isPresent();
            assertThat(rows.next()).isTrue();
            assertThat(rows.rowNumber()).isEqualTo(1);
            assertThat(rows.get("PATIENT_ID")).isEqualTo("P1");
            assertThat(rows.get("date")).startsWith("2021-03-04T10:15");
            assertThat(rows.get("text")).isEqualTo("Started olanzapine 10mg.");
            assertThat(rows.next()).isTrue();
            assertThat(rows.get("date")).isEmpty();
            assertThat(rows.get("no_such_column")).isEmpty();
            assertThat(rows.next()).isFalse();
        }
        assertThat(c.isClosed()).isTrue();
    }
}
