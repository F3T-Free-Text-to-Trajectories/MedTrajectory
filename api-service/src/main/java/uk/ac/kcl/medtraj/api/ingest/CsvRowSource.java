package uk.ac.kcl.medtraj.api.ingest;

import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.List;

/** Rows from an uploaded CSV file. */
public final class CsvRowSource implements RowSource {

    private final Reader reader;
    private final CSVParser parser;
    private final Iterator<CSVRecord> it;
    private CSVRecord current;

    private CsvRowSource(Reader reader) throws IOException {
        this.reader = reader;
        this.parser = CsvSupport.open(reader);
        this.it = parser.iterator();
    }

    public static CsvRowSource open(Path file) throws IOException {
        return new CsvRowSource(Files.newBufferedReader(file, StandardCharsets.UTF_8));
    }

    public static CsvRowSource of(Reader reader) throws IOException {
        return new CsvRowSource(reader);
    }

    @Override
    public List<String> headers() {
        return parser.getHeaderNames();
    }

    @Override
    public boolean next() {
        if (!it.hasNext()) return false;
        current = it.next();
        return true;
    }

    @Override
    public String get(String column) {
        if (current == null || column == null || !current.isSet(column)) return "";
        String v = current.get(column);
        return v == null ? "" : v.trim();
    }

    /** Row number counting the header as row 1, as a spreadsheet would show it. */
    @Override
    public long rowNumber() {
        return current == null ? 0 : current.getRecordNumber() + 1;
    }

    @Override
    public String describe() {
        return "CSV file";
    }

    @Override
    public void close() throws IOException {
        try {
            parser.close();
        } finally {
            reader.close();
        }
    }
}
