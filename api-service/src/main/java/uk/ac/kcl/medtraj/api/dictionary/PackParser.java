package uk.ac.kcl.medtraj.api.dictionary;

import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

/**
 * Reads a terminology download into codes. Three formats, recognised from the content:
 * <ul>
 *   <li>OBO (HPO, Mondo, ChEBI): {@code [Term]} stanzas; terms of other ontologies imported into the file and
 *       obsolete terms are skipped;</li>
 *   <li>dm+d XML: the virtual therapeutic moiety file ({@code f_vtm2_*.xml}), ingredient-level medicines;</li>
 *   <li>TSV with a header: {@code code, label, synonyms, parents} (the last two separated by "|").</li>
 * </ul>
 * A gzipped file is unpacked on the fly. No terminology content is kept in the repository: each site loads its own
 * download.
 */
public final class PackParser {

    public record Code(String code, String label, List<String> synonyms, List<String> parents) {
    }

    /** What was read: the release stated in the file (OBO data-version), if any. */
    public record Result(String statedRelease, int codes) {
    }

    private static final Pattern SYNONYM = Pattern.compile("^synonym:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"\\s*(EXACT|RELATED|NARROW|BROAD)?");
    private static final Pattern DATA_VERSION = Pattern.compile("^data-version:\\s*(\\S+)");

    private PackParser() {
    }

    /**
     * @param prefix the system's own code prefix in OBO files ("HP"), to skip imported terms; ignored for dm+d and TSV
     */
    public static Result parse(InputStream raw, String prefix, Consumer<Code> sink) throws IOException {
        BufferedInputStream in = new BufferedInputStream(raw, 1 << 16);
        in.mark(2);
        int b1 = in.read();
        int b2 = in.read();
        in.reset();
        InputStream data = b1 == 0x1f && b2 == 0x8b ? new BufferedInputStream(new GZIPInputStream(in), 1 << 16) : in;
        data.mark(4096);
        byte[] head = data.readNBytes(4096);
        data.reset();
        String start = new String(head, StandardCharsets.UTF_8).stripLeading();
        if (start.startsWith("<")) return dmd(data, sink);
        BufferedReader reader = new BufferedReader(new InputStreamReader(data, StandardCharsets.UTF_8));
        if (start.startsWith("format-version:") || start.contains("\n[Term]")) return obo(reader, prefix, sink);
        return tsv(reader, sink);
    }

    static Result obo(BufferedReader reader, String prefix, Consumer<Code> sink) throws IOException {
        String release = null;
        String want = prefix == null ? null : prefix.toUpperCase(Locale.ROOT) + ":";
        int count = 0;
        boolean inTerm = false;
        String id = null;
        String name = null;
        boolean obsolete = false;
        List<String> synonyms = new ArrayList<>();
        List<String> parents = new ArrayList<>();
        String line;
        while (true) {
            line = reader.readLine();
            boolean stanza = line == null || line.startsWith("[");
            if (stanza) {
                if (inTerm && id != null && name != null && !obsolete && (want == null || id.startsWith(want))) {
                    sink.accept(new Code(id, name, List.copyOf(synonyms), List.copyOf(parents)));
                    count++;
                }
                if (line == null) break;
                inTerm = line.trim().equals("[Term]");
                id = null;
                name = null;
                obsolete = false;
                synonyms.clear();
                parents.clear();
                continue;
            }
            if (!inTerm) {
                Matcher dv = DATA_VERSION.matcher(line);
                if (release == null && dv.find()) release = dv.group(1);
                continue;
            }
            if (line.startsWith("id:")) id = line.substring(3).trim();
            else if (line.startsWith("name:")) name = line.substring(5).trim();
            else if (line.startsWith("is_obsolete:")) obsolete = line.contains("true");
            else if (line.startsWith("is_a:")) {
                String p = line.substring(5).trim();
                int bang = p.indexOf(' ');
                parents.add(bang > 0 ? p.substring(0, bang) : p);
            } else if (line.startsWith("synonym:")) {
                Matcher m = SYNONYM.matcher(line);
                if (m.find() && !"NARROW".equals(m.group(2)) && !"BROAD".equals(m.group(2))) {
                    synonyms.add(m.group(1).replace("\\\"", "\""));
                }
            }
        }
        return new Result(release, count);
    }

    static Result dmd(InputStream in, Consumer<Code> sink) throws IOException {
        int count = 0;
        try {
            XMLInputFactory f = XMLInputFactory.newFactory();
            f.setProperty(XMLInputFactory.SUPPORT_DTD, false);
            f.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
            XMLStreamReader x = f.createXMLStreamReader(in);
            String id = null;
            String name = null;
            String abbrev = null;
            boolean invalid = false;
            String element = null;
            StringBuilder text = new StringBuilder();
            while (x.hasNext()) {
                int ev = x.next();
                if (ev == XMLStreamConstants.START_ELEMENT) {
                    element = x.getLocalName();
                    text.setLength(0);
                    if ("VTM".equals(element)) {
                        id = null;
                        name = null;
                        abbrev = null;
                        invalid = false;
                    }
                } else if (ev == XMLStreamConstants.CHARACTERS || ev == XMLStreamConstants.CDATA) {
                    text.append(x.getText());
                } else if (ev == XMLStreamConstants.END_ELEMENT) {
                    String end = x.getLocalName();
                    String value = text.toString().trim();
                    switch (end) {
                        case "VTMID" -> id = value;
                        case "NM" -> name = value;
                        case "ABBREVNM" -> abbrev = value;
                        case "INVALID" -> invalid = "1".equals(value);
                        case "VTM" -> {
                            if (id != null && name != null && !invalid) {
                                sink.accept(new Code(id, name, abbrev == null || abbrev.isBlank() ? List.of() : List.of(abbrev), List.of()));
                                count++;
                            }
                        }
                        default -> {
                        }
                    }
                    text.setLength(0);
                }
            }
        } catch (XMLStreamException e) {
            throw new IOException("Not a readable dm+d XML file: " + e.getMessage(), e);
        }
        return new Result(null, count);
    }

    static Result tsv(BufferedReader reader, Consumer<Code> sink) throws IOException {
        String header = reader.readLine();
        if (header == null) return new Result(null, 0);
        List<String> cols = List.of(header.toLowerCase(Locale.ROOT).split("\t", -1));
        int code = cols.indexOf("code");
        int label = cols.indexOf("label");
        if (code < 0 || label < 0) {
            throw new IOException("Unrecognised file: expected OBO, dm+d XML or a TSV with 'code' and 'label' columns");
        }
        int syn = cols.indexOf("synonyms");
        int par = cols.indexOf("parents");
        int count = 0;
        String line;
        while ((line = reader.readLine()) != null) {
            if (line.isBlank()) continue;
            String[] f = line.split("\t", -1);
            if (f.length <= Math.max(code, label) || f[code].isBlank() || f[label].isBlank()) continue;
            sink.accept(new Code(f[code].trim(), f[label].trim(), split(f, syn), split(f, par)));
            count++;
        }
        return new Result(null, count);
    }

    private static List<String> split(String[] f, int i) {
        if (i < 0 || i >= f.length || f[i].isBlank()) return List.of();
        return List.of(f[i].split("\\|")).stream().map(String::trim).filter(s -> !s.isEmpty()).toList();
    }
}
