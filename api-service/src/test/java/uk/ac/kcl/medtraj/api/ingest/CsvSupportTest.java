package uk.ac.kcl.medtraj.api.ingest;

import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CsvSupportTest {

    @Test
    void parsesCommonDateFormats() {
        assertThat(CsvSupport.parseDate("2021-03-04")).isEqualTo(LocalDate.of(2021, 3, 4));
        assertThat(CsvSupport.parseDate("2021-03-04T10:15:00Z")).isEqualTo(LocalDate.of(2021, 3, 4));
        assertThat(CsvSupport.parseDate("2021-03-04 10:15:00")).isEqualTo(LocalDate.of(2021, 3, 4));
        assertThat(CsvSupport.parseDate("04/03/2021")).isEqualTo(LocalDate.of(2021, 3, 4));
        assertThat(CsvSupport.parseDate("4/3/2021")).isEqualTo(LocalDate.of(2021, 3, 4));
        assertThat(CsvSupport.parseDate("04 Mar 2021")).isEqualTo(LocalDate.of(2021, 3, 4));
        assertThatThrownBy(() -> CsvSupport.parseDate("yesterday")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void resolvesHeaderAliasesAndMultilineText() throws Exception {
        String csv = "﻿Patient_ID,Note_Date,Document_Type,Note_Text\n"
                + "P1,2020-01-01,Letter,\"Line one.\nLine two, with comma.\"\n";
        try (CSVParser p = CsvSupport.open(new StringReader(csv))) {
            List<String> headers = p.getHeaderNames();
            assertThat(CsvSupport.column(headers, CsvSupport.PATIENT)).contains("Patient_ID");
            assertThat(CsvSupport.column(headers, CsvSupport.DATE)).contains("Note_Date");
            assertThat(CsvSupport.column(headers, CsvSupport.TEXT)).contains("Note_Text");
            assertThat(CsvSupport.column(headers, CsvSupport.NOTE_TYPE)).contains("Document_Type");
            CSVRecord r = p.iterator().next();
            assertThat(r.get("note_text")).isEqualTo("Line one.\nLine two, with comma.");
        }
    }
}
