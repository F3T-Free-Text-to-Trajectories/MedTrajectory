package uk.ac.kcl.medtraj.api.fhir;

import org.hl7.fhir.r4.model.CodeSystem;
import org.hl7.fhir.r4.model.ConceptMap;
import org.hl7.fhir.r4.model.MetadataResource;
import org.junit.jupiter.api.Test;
import uk.ac.kcl.medtraj.api.dictionary.MappedCsvTest;
import uk.ac.kcl.medtraj.api.dictionary.OpenReleaseAccess;
import uk.ac.kcl.medtraj.api.dictionary.ReleaseSnapshot;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.assertj.core.api.Assertions.assertThat;

/** Phase 5: the FHIR terminology resources are valid R4 and say the same as the SSSOM files. */
class FhirTerminologyTest {

    static ReleaseSnapshot snapshot() {
        return MappedCsvTest.snapshotForOthers();
    }

    @Test
    void resourcesAreValidR4() {
        List<MetadataResource> rs = FhirTerminology.build(snapshot().openOnly());
        R4Validator v = new R4Validator(rs);
        for (MetadataResource r : rs) assertThat(v.errors(r)).as(r.getUrl()).isEmpty();
    }

    @Test
    void everySssomRowIsAConceptMapTargetAndViceVersa() {
        ReleaseSnapshot snap = snapshot().openOnly();
        for (ReleaseSnapshot.CodeSystemInfo s : snap.systems()) {
            List<String> sssom = OpenReleaseAccess.sssom(snap, s).lines().filter(l -> !l.startsWith("#")).skip(1)
                    .map(l -> l.split("\t")).map(f -> f[0].substring("MEDTRAJ:".length()) + " " + f[2] + " " + f[3]).sorted().toList();
            ConceptMap cm = FhirTerminology.build(snap).stream().filter(r -> r instanceof ConceptMap)
                    .map(r -> (ConceptMap) r).filter(c -> c.getGroupFirstRep().getTarget().equals(s.fhirSystem()))
                    .findFirst().orElseThrow();
            List<String> fhir = new ArrayList<>();
            for (ConceptMap.SourceElementComponent e : cm.getGroupFirstRep().getElement()) {
                for (ConceptMap.TargetElementComponent t : e.getTarget()) fhir.add(e.getCode() + " " + t.getComment() + " " + s.curie(t.getCode()));
            }
            assertThat(fhir.stream().sorted().toList()).isEqualTo(sssom);
        }
    }

    @Test
    void openReleaseHoldsOnlyOpenSystemsAndAFhirPackage() throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        OpenReleaseAccess.write(snapshot(), b);
        Map<String, byte[]> files = new HashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(b.toByteArray()))) {
            ZipEntry e;
            while ((e = zip.getNextEntry()) != null) files.put(e.getName(), zip.readAllBytes());
        }
        String dir = "medtrajectory-dictionary-1.0.0/";
        assertThat(files).containsKeys(dir + "concepts.tsv", dir + "mappings/HP.sssom.tsv", dir + "fhir/package.tgz",
                dir + "ATTRIBUTION.md", dir + "LICENSE.md");
        assertThat(files.keySet()).noneMatch(n -> n.contains("mappings/LIC"));
        String all = new String(files.get(dir + "mappings/HP.sssom.tsv"), StandardCharsets.UTF_8)
                + new String(files.get(dir + "ATTRIBUTION.md"), StandardCharsets.UTF_8);
        assertThat(all).doesNotContain("Licensed sedation").contains("HP:9000003");

        // the package is a gzipped tar with package.json and one file per resource
        byte[] tar = new GZIPInputStream(new ByteArrayInputStream(files.get(dir + "fhir/package.tgz"))).readAllBytes();
        String names = new String(tar, StandardCharsets.US_ASCII);
        assertThat(names).contains("package/package.json", "package/CodeSystem-medtrajectory-side-effect.json",
                "package/ConceptMap-medtrajectory-to-hp.json").doesNotContain("medtrajectory-to-lic");
        assertThat(tar.length % 512).isZero();
    }

    @Test
    void codeSystemsCarryEveryConceptOfTheirKind() {
        CodeSystem se = (CodeSystem) FhirTerminology.build(snapshot()).stream()
                .filter(r -> r.getUrl().endsWith("/CodeSystem/medtrajectory-side-effect")).findFirst().orElseThrow();
        assertThat(se.getConcept()).extracting(CodeSystem.ConceptDefinitionComponent::getCode)
                .containsExactly("sedation", "weight_gain");
        assertThat(se.getVersion()).isEqualTo("1.0.0");
    }
}
