package uk.ac.kcl.medtraj.api.dictionary;

import uk.ac.kcl.medtraj.api.fhir.FhirPackage;

import java.io.IOException;
import java.io.OutputStream;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * The open release of a dictionary version (docs/CONCEPT-DICTIONARY.md, section 5): {@code concepts.tsv}, one SSSOM
 * mapping set per open terminology, the FHIR package, attribution and licence. Only systems marked open are ever
 * included: mappings to licensed terminologies stay in the deployment.
 */
public final class OpenRelease {

    public static final String LICENCE_URL = "https://creativecommons.org/licenses/by/4.0/";

    private OpenRelease() {
    }

    public static void write(ReleaseSnapshot full, OutputStream out) throws IOException {
        ReleaseSnapshot snap = full.openOnly();
        String dir = "medtrajectory-dictionary-" + snap.version() + "/";
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            put(zip, dir + "concepts.tsv", conceptsTsv(snap));
            for (ReleaseSnapshot.CodeSystemInfo s : snap.systems()) {
                if (!snap.mappingsTo(s.id()).isEmpty()) put(zip, dir + "mappings/" + s.id() + ".sssom.tsv", sssom(snap, s));
            }
            zip.putNextEntry(new ZipEntry(dir + "fhir/package.tgz"));
            FhirPackage.write(snap, zip);
            zip.closeEntry();
            put(zip, dir + "ATTRIBUTION.md", attribution(snap));
            put(zip, dir + "LICENSE.md", "MedTrajectory concept dictionary release " + snap.version()
                    + ", by the F3T project, is published under the Creative Commons Attribution 4.0 International "
                    + "licence (CC BY 4.0): " + LICENCE_URL + "\n\nThe mapped terminologies keep their own licences: see "
                    + "ATTRIBUTION.md.\n");
        }
    }

    private static void put(ZipOutputStream zip, String name, String text) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(text.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    static String conceptsTsv(ReleaseSnapshot snap) {
        StringBuilder b = new StringBuilder("id\tkind\tlabel\tvalue_set\tdefinition\tstatus\treplaced_by\tadded_in\n");
        for (ReleaseSnapshot.Concept c : snap.concepts()) {
            b.append(String.join("\t", c.id(), c.kind(), tsv(c.label()), tsv(c.valueSet()), tsv(c.definition()),
                    c.status(), tsv(c.replacedBy()), tsv(c.addedIn()))).append('\n');
        }
        return b.toString();
    }

    /** An SSSOM/TSV mapping set: YAML metadata in "#" lines, then the mappings. */
    static String sssom(ReleaseSnapshot snap, ReleaseSnapshot.CodeSystemInfo s) {
        Map<String, ReleaseSnapshot.Concept> concepts = snap.concepts().stream()
                .collect(Collectors.toMap(ReleaseSnapshot.Concept::id, Function.identity()));
        StringWriter w = new StringWriter();
        String base = snap.canonicalBase();
        w.write("#curie_map:\n");
        w.write("#  MEDTRAJ: " + base + "/concept/\n");
        w.write("#  " + s.id() + ": " + s.iriPrefix() + "\n");
        w.write("#  semapv: https://w3id.org/semapv/vocab/\n");
        w.write("#  skos: http://www.w3.org/2004/02/skos/core#\n");
        w.write("#mapping_set_id: " + base + "/dictionary/" + snap.version() + "/mappings/" + s.id() + ".sssom.tsv\n");
        w.write("#mapping_set_version: " + snap.version() + "\n");
        w.write("#mapping_set_title: MedTrajectory concepts mapped to " + s.name() + "\n");
        w.write("#license: " + LICENCE_URL + "\n");
        w.write("#mapping_date: " + snap.createdAt().atZone(ZoneOffset.UTC).toLocalDate() + "\n");
        w.write("#subject_source: " + base + "/dictionary\n");
        w.write("#subject_source_version: " + snap.version() + "\n");
        w.write("#object_source: " + s.fhirSystem() + "\n");
        if (s.release() != null) w.write("#object_source_version: " + s.release() + "\n");
        w.write(String.join("\t", List.of("subject_id", "subject_label", "predicate_id", "object_id", "object_label",
                "mapping_justification", "author_label", "reviewer_label", "mapping_date", "comment")) + "\n");
        for (ReleaseSnapshot.Mapping m : snap.mappingsTo(s.id())) {
            ReleaseSnapshot.Concept c = concepts.get(m.conceptId());
            w.write(String.join("\t", "MEDTRAJ:" + m.conceptId(), tsv(c == null ? null : c.label()),
                    ConceptMapping.Predicate.valueOf(m.predicate()).curie(), s.curie(m.code()), tsv(m.codeLabel()),
                    ConceptMapping.Justification.valueOf(m.justification()).curie(), tsv(m.author()), tsv(m.reviewer()),
                    m.reviewedAt() == null ? "" : m.reviewedAt().atZone(ZoneOffset.UTC).toLocalDate().toString(),
                    tsv(m.comment())) + "\n");
        }
        return w.toString();
    }

    static String attribution(ReleaseSnapshot snap) {
        StringBuilder b = new StringBuilder("# Attribution\n\nMedTrajectory concept dictionary release " + snap.version()
                + " (the F3T project), CC BY 4.0.\n\nThis release contains mappings to the following terminologies. "
                + "Each keeps its own licence; their content is not included or modified, only their codes and labels "
                + "are referenced.\n\n");
        for (ReleaseSnapshot.CodeSystemInfo s : snap.systems()) {
            if (snap.mappingsTo(s.id()).isEmpty()) continue;
            b.append("- **").append(s.name()).append("** (").append(s.id()).append("), release ")
                    .append(s.release() == null ? "not recorded" : s.release()).append(": ").append(s.licence()).append('\n');
        }
        b.append("\nATC codes, where shown in MedTrajectory, are by reference only: the ATC index itself is not "
                + "redistributed (WHO Collaborating Centre for Drug Statistics Methodology).\n");
        return b.toString();
    }

    private static String tsv(String s) {
        return s == null ? "" : s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ');
    }
}
