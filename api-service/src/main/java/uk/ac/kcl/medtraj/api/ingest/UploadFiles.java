package uk.ac.kcl.medtraj.api.ingest;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Stages an uploaded CSV on disk. The upload may be the CSV itself, a gzip of it (.csv.gz) or a zip holding one CSV:
 * compressed files are recognised by their first bytes, not their name, and unpacked as they are read, so a large
 * extract fits under the upload size limit and is never held in memory.
 */
final class UploadFiles {

    /** The upload is not a usable CSV (an empty zip, several CSVs in one zip, or more data than allowed). */
    static final class BadUpload extends IOException {
        BadUpload(String message) {
            super(message);
        }
    }

    private UploadFiles() {
    }

    /** Writes the CSV in {@code in} to {@code target}, unpacking gzip or zip; at most {@code maxBytes} are written. */
    static void stage(InputStream in, Path target, long maxBytes) throws IOException {
        BufferedInputStream buf = new BufferedInputStream(in, 1 << 16);
        buf.mark(4);
        int b0 = buf.read(), b1 = buf.read(), b2 = buf.read(), b3 = buf.read();
        buf.reset();
        if (b0 == 0x1f && b1 == 0x8b) {
            try (InputStream gz = new GZIPInputStream(buf, 1 << 16)) {
                copy(gz, target, maxBytes);
            }
        } else if (b0 == 'P' && b1 == 'K' && b2 == 3 && b3 == 4) {
            unzip(buf, target, maxBytes);
        } else {
            copy(buf, target, maxBytes);
        }
    }

    private static void unzip(InputStream in, Path target, long maxBytes) throws IOException {
        boolean found = false;
        try (ZipInputStream zip = new ZipInputStream(in)) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null; ) {
                String name = e.getName();
                String base = name.substring(name.lastIndexOf('/') + 1);
                if (e.isDirectory() || name.startsWith("__MACOSX/") || base.startsWith(".")) continue;
                String lower = base.toLowerCase(Locale.ROOT);
                if (!lower.endsWith(".csv") && !lower.endsWith(".txt")) continue;
                if (found) throw new BadUpload("The zip holds more than one CSV file. Zip one CSV per upload.");
                copy(zip, target, maxBytes);
                found = true;
            }
        }
        if (!found) throw new BadUpload("The zip holds no CSV file.");
    }

    private static void copy(InputStream in, Path target, long maxBytes) throws IOException {
        byte[] buffer = new byte[1 << 16];
        long total = 0;
        try (OutputStream out = Files.newOutputStream(target)) {
            for (int n; (n = in.read(buffer)) > 0; ) {
                total += n;
                if (total > maxBytes) {
                    throw new BadUpload("The file unpacks to more than " + (maxBytes >> 20)
                            + " MB, the most this deployment accepts (MAX_UNPACKED_UPLOAD_MB).");
                }
                out.write(buffer, 0, n);
            }
        }
    }
}
