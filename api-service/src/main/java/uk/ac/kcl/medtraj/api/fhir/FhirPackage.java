package uk.ac.kcl.medtraj.api.fhir;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.hl7.fhir.r4.model.MetadataResource;
import uk.ac.kcl.medtraj.api.dictionary.ReleaseSnapshot;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

/**
 * Writes a dictionary release as a FHIR NPM package ({@code package.tgz}), which FHIR terminology servers and the
 * HL7 validator can load: {@code package/package.json}, {@code package/.index.json} and one JSON file per resource.
 */
public final class FhirPackage {

    public static final String NAME = "medtrajectory.dictionary";

    private FhirPackage() {
    }

    public static void write(ReleaseSnapshot snap, OutputStream out) throws IOException {
        ObjectMapper json = new ObjectMapper();
        List<MetadataResource> resources = FhirTerminology.build(snap);
        Map<String, byte[]> files = new LinkedHashMap<>();

        ObjectNode pkg = json.createObjectNode();
        pkg.put("name", NAME);
        pkg.put("version", snap.version());
        pkg.put("description", "MedTrajectory concept dictionary (F3T project): concepts, outcome value sets and "
                + "mappings to open terminologies.");
        pkg.put("license", "CC-BY-4.0");
        pkg.put("author", "The F3T project");
        pkg.put("canonical", snap.canonicalBase());
        pkg.putArray("fhirVersions").add("4.0.1");
        pkg.putObject("dependencies").put("hl7.fhir.r4.core", "4.0.1");
        files.put("package/package.json", json.writerWithDefaultPrettyPrinter().writeValueAsBytes(pkg));

        ObjectNode index = json.createObjectNode();
        index.put("index-version", 1);
        ArrayNode entries = index.putArray("files");
        for (MetadataResource r : resources) {
            String type = r.fhirType();
            String name = type + "-" + r.getIdElement().getIdPart() + ".json";
            files.put("package/" + name, FhirSupport.json(r, true).getBytes(StandardCharsets.UTF_8));
            ObjectNode e = entries.addObject();
            e.put("filename", name);
            e.put("resourceType", type);
            e.put("id", r.getIdElement().getIdPart());
            e.put("url", r.getUrl());
            e.put("version", r.getVersion());
        }
        files.put("package/.index.json", json.writerWithDefaultPrettyPrinter().writeValueAsBytes(index));

        GZIPOutputStream gz = new GZIPOutputStream(out);
        long mtime = snap.createdAt().getEpochSecond();
        for (Map.Entry<String, byte[]> f : files.entrySet()) Tar.entry(gz, f.getKey(), f.getValue(), mtime);
        Tar.end(gz);
        gz.finish();
    }

    public static byte[] bytes(ReleaseSnapshot snap) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        write(snap, b);
        return b.toByteArray();
    }

    /** The few lines of POSIX ustar needed for a package: regular files only. */
    static final class Tar {

        private Tar() {
        }

        static void entry(OutputStream out, String name, byte[] data, long mtime) throws IOException {
            byte[] h = new byte[512];
            put(h, 0, 100, name);
            put(h, 100, 8, octal(0644, 7));
            put(h, 108, 8, octal(0, 7));
            put(h, 116, 8, octal(0, 7));
            put(h, 124, 12, octal(data.length, 11));
            put(h, 136, 12, octal(mtime, 11));
            for (int i = 148; i < 156; i++) h[i] = ' ';
            h[156] = '0';
            put(h, 257, 6, "ustar");
            put(h, 263, 2, "00");
            long sum = 0;
            for (byte b : h) sum += b & 0xff;
            put(h, 148, 8, octal(sum, 6) + "\0 ");
            out.write(h);
            out.write(data);
            int pad = (512 - data.length % 512) % 512;
            out.write(new byte[pad]);
        }

        static void end(OutputStream out) throws IOException {
            out.write(new byte[1024]);
        }

        private static String octal(long v, int width) {
            String s = Long.toOctalString(v);
            return "0".repeat(Math.max(0, width - s.length())) + s;
        }

        private static void put(byte[] h, int off, int len, String s) {
            byte[] b = s.getBytes(StandardCharsets.US_ASCII);
            if (b.length > len) throw new IllegalArgumentException("Too long for a tar header: " + s);
            System.arraycopy(b, 0, h, off, b.length);
        }
    }
}
