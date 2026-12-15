package uk.ac.kcl.medtraj.api.dictionary;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.GZIPOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Terminology downloads are read from each site's own files; these are small synthetic stand-ins. */
class PackParserTest {

    static final String OBO = """
            format-version: 1.2
            data-version: hp/releases/2099-01-01

            [Term]
            id: HP:9000001
            name: Example drowsiness
            synonym: "Example sleepiness" EXACT []
            synonym: "Example narrower thing" NARROW []
            is_a: HP:9000000 ! Example parent

            [Term]
            id: HP:9000002
            name: Example obsolete term
            is_obsolete: true

            [Term]
            id: UBERON:0000001
            name: Imported term from another ontology

            [Typedef]
            id: part_of
            name: part of
            """;

    @Test
    void readsOboTermsSkippingObsoleteAndImportedOnes() throws IOException {
        List<PackParser.Code> codes = new ArrayList<>();
        PackParser.Result r = PackParser.parse(in(OBO), "HP", codes::add);
        assertThat(r.statedRelease()).isEqualTo("hp/releases/2099-01-01");
        assertThat(codes).containsExactly(new PackParser.Code("HP:9000001", "Example drowsiness",
                List.of("Example sleepiness"), List.of("HP:9000000")));
    }

    @Test
    void readsGzippedFiles() throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        try (GZIPOutputStream gz = new GZIPOutputStream(b)) {
            gz.write(OBO.getBytes(StandardCharsets.UTF_8));
        }
        List<PackParser.Code> codes = new ArrayList<>();
        PackParser.parse(new ByteArrayInputStream(b.toByteArray()), "HP", codes::add);
        assertThat(codes).hasSize(1);
    }

    @Test
    void readsDmdVirtualTherapeuticMoieties() throws IOException {
        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <VIRTUAL_THERAPEUTIC_MOIETIES>
                  <VTM><VTMID>900000000000001</VTMID><NM>Examplazine</NM><ABBREVNM>Examplaz</ABBREVNM></VTM>
                  <VTM><VTMID>900000000000002</VTMID><INVALID>1</INVALID><NM>Withdrawn example</NM></VTM>
                </VIRTUAL_THERAPEUTIC_MOIETIES>
                """;
        List<PackParser.Code> codes = new ArrayList<>();
        PackParser.parse(in(xml), "DMD", codes::add);
        assertThat(codes).containsExactly(new PackParser.Code("900000000000001", "Examplazine", List.of("Examplaz"), List.of()));
    }

    @Test
    void readsTsvAndRefusesUnknownFiles() throws IOException {
        List<PackParser.Code> codes = new ArrayList<>();
        PackParser.parse(in("code\tlabel\tsynonyms\nX:1\tOne\ta|b\n"), "X", codes::add);
        assertThat(codes).containsExactly(new PackParser.Code("X:1", "One", List.of("a", "b"), List.of()));
        assertThatThrownBy(() -> PackParser.parse(in("just some text\n"), "X", c -> { }))
                .isInstanceOf(IOException.class);
    }

    private static ByteArrayInputStream in(String s) {
        return new ByteArrayInputStream(s.getBytes(StandardCharsets.UTF_8));
    }
}
