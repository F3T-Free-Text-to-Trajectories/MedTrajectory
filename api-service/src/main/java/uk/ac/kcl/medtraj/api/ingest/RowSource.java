package uk.ac.kcl.medtraj.api.ingest;

import java.util.List;

/**
 * A stream of tabular rows with named columns, so that CSV uploads and database queries go
 * through the same validation and ingestion code.
 */
public interface RowSource extends AutoCloseable {

    /** Column names as they appear in the source (CSV header or SQL column labels). */
    List<String> headers();

    /** Advances to the next row; false when there are no more rows. */
    boolean next() throws Exception;

    /** Trimmed value of a column in the current row ("" when null or missing). */
    String get(String column) throws Exception;

    /** 1-based number of the current row, for error messages. */
    long rowNumber();

    /** Short description of where the rows come from, for job messages. */
    String describe();

    @Override
    void close() throws Exception;
}
