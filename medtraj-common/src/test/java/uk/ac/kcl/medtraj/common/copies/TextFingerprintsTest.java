package uk.ac.kcl.medtraj.common.copies;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class TextFingerprintsTest {

    static final String OLD_LETTER = "Dear Dr Smith, I reviewed ZZZZZ in clinic today. He is currently taking clozapine 300mg "
            + "at night and reports excessive salivation and some weight gain, but his voices are much quieter and he is "
            + "sleeping better. We agreed to continue at the same dose and to recheck his clozapine level next month. "
            + "Yours sincerely";

    @Test
    void findsAPastedLetterAndWhereItIs() {
        String note = "Bundle received from the GP practice. " + OLD_LETTER + " End of attached correspondence.";
        List<TextFingerprints.Span> shared = TextFingerprints.shared(note, "Clinic letter: " + OLD_LETTER, 30);
        assertThat(shared).hasSize(1);
        TextFingerprints.Span s = shared.get(0);
        assertThat(note.substring(s.start(), s.end())).startsWith("Dear Dr Smith").endsWith("Yours sincerely");
        assertThat(s.covers(note.indexOf("clozapine"), note.indexOf("clozapine") + 9)).isTrue();
        assertThat(s.covers(0, 6)).isFalse();
    }

    @Test
    void ignoresCaseSpacingAndPunctuationAndSurvivesASmallEdit() {
        String edited = OLD_LETTER.toUpperCase().replace(",", "").replace("  ", " ").replace("much quieter", "a lot quieter");
        List<TextFingerprints.Span> shared = TextFingerprints.shared(edited, OLD_LETTER, 30);
        assertThat(shared).hasSize(1);
        assertThat(shared.get(0).words()).isGreaterThan(50);
    }

    @Test
    void shortCommonPhrasesAreNotCopies() {
        String a = "No thoughts of self harm or harm to others. Mental state settled. Continue current plan.";
        String b = "Reviewed at home. No thoughts of self harm or harm to others. Mental state settled. Plan agreed.";
        assertThat(TextFingerprints.shared(a, b, 30)).isEmpty();
    }

    @Test
    void anySharedStretchOfFifteenWordsSharesAFingerprint() {
        String common = "patient was seen with his mother who reported that he had been sleeping poorly for two weeks now";
        Set<String> a = new HashSet<>(TextFingerprints.fingerprints("Earlier unrelated text about housing. " + common + " and more.", 0));
        Set<String> b = new HashSet<>(TextFingerprints.fingerprints("Different start entirely here: " + common + ". Then other words.", 0));
        a.retainAll(b);
        assertThat(a).isNotEmpty();
    }

    @Test
    void longNotesKeepAnEvenSampleOfFingerprints() {
        String text = String.join(" ", java.util.Collections.nCopies(400, "word")) + " " + OLD_LETTER.repeat(30);
        assertThat(TextFingerprints.fingerprints(text, 50)).hasSizeLessThanOrEqualTo(50);
        assertThat(TextFingerprints.fingerprints("", 50)).isEmpty();
    }
}
