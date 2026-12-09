package uk.ac.kcl.medtraj.api.ingest;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.GZIPOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class UploadFilesTest {

    static final String CSV = "note_id,patient_id,date,text\nN1,P1,2020-01-01,\"Started olanzapine,\nline two\"\n";
    static final long MB = 1024 * 1024;

    @TempDir Path dir;

    private String stage(byte[] upload, long max) throws Exception {
        Path out = dir.resolve("out.csv");
        UploadFiles.stage(new ByteArrayInputStream(upload), out, max);
        return Files.readString(out);
    }

    private static byte[] zip(String... namesAndContents) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(bytes)) {
            for (int i = 0; i < namesAndContents.length; i += 2) {
                z.putNextEntry(new ZipEntry(namesAndContents[i]));
                z.write(namesAndContents[i + 1].getBytes(StandardCharsets.UTF_8));
                z.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    @Test
    void plainCsvIsStoredUnchanged() throws Exception {
        assertThat(stage(CSV.getBytes(StandardCharsets.UTF_8), MB)).isEqualTo(CSV);
    }

    @Test
    void gzipIsUnpackedWhateverItsName() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (GZIPOutputStream gz = new GZIPOutputStream(bytes)) {
            gz.write(CSV.getBytes(StandardCharsets.UTF_8));
        }
        assertThat(stage(bytes.toByteArray(), MB)).isEqualTo(CSV);
    }

    @Test
    void zipWithOneCsvIsUnpackedIgnoringFoldersAndMacMetadata() throws Exception {
        byte[] z = zip("__MACOSX/._notes.csv", "junk", "export/.DS_Store", "junk", "export/notes.csv", CSV);
        assertThat(stage(z, MB)).isEqualTo(CSV);
    }

    @Test
    void zipWithoutCsvOrWithSeveralIsRefused() {
        assertThatThrownBy(() -> stage(zip("readme.pdf", "x"), MB)).isInstanceOf(UploadFiles.BadUpload.class)
                .hasMessageContaining("no CSV");
        assertThatThrownBy(() -> stage(zip("a.csv", CSV, "b.csv", CSV), MB)).isInstanceOf(UploadFiles.BadUpload.class)
                .hasMessageContaining("more than one CSV");
    }

    @Test
    void unpackingStopsAtTheLimit() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (GZIPOutputStream gz = new GZIPOutputStream(bytes)) {
            gz.write(new byte[(int) (3 * MB)]);   // compresses to a few kB
        }
        assertThatThrownBy(() -> stage(bytes.toByteArray(), MB)).isInstanceOf(UploadFiles.BadUpload.class)
                .hasMessageContaining("more than 1 MB");
    }
}
