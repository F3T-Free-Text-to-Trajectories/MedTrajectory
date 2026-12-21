import json
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
from fastapi.testclient import TestClient  # noqa: E402

import app as A  # noqa: E402

CONCEPTS = [{"id": "olanzapine", "name": "Olanzapine", "synonyms": ["Zyprexa"]},
            {"id": "clozapine", "name": "Clozapine", "synonyms": ["Clozaril"]},
            {"id": "aripiprazole", "name": "Aripiprazole", "synonyms": ["Abilify"]}]
KEY = A.scope_key([A.Concept(**c) for c in CONCEPTS])
client = TestClient(A.app)


def run(text):
    r = client.post("/extract", json={"scope_key": KEY, "text": text, "concepts": CONCEPTS})
    assert r.status_code == 200, r.text
    return [(m["text"], m["concept_id"], {k for k in ("negated", "hypothetical", "historical", "family") if m[k]})
            for m in r.json()["mentions"]]


def test_unknown_scope_asks_for_concepts():
    r = client.post("/extract", json={"scope_key": "nope", "text": "olanzapine"})
    assert r.status_code == 409


def test_context_and_sections():
    got = run("Past psychiatric history: treated with Olanzapine.\n\nPlan: consider clozapine. "
              "Denies taking zyprexa. Mother was on clozapine.")
    assert got == [("Olanzapine", "olanzapine", {"historical"}), ("clozapine", "clozapine", {"hypothetical"}),
                   ("zyprexa", "olanzapine", {"negated"}), ("clozapine", "clozapine", {"historical", "family"})]


def test_uk_phrasings():
    got = run("Previously tried clozapine. Started aripiprazole 10mg today. Olanzapine to be considered. "
              "Has never been on Abilify.")
    assert got == [("clozapine", "clozapine", {"historical"}), ("aripiprazole", "aripiprazole", set()),
                   ("Olanzapine", "olanzapine", {"hypothetical"}), ("Abilify", "aripiprazole", {"negated"})]


def test_offsets_are_code_points_and_cached_scope_is_reused():
    text = "\U0001F600 olanzapine"
    run(text)
    r = client.post("/extract", json={"scope_key": KEY, "text": text})
    m = r.json()["mentions"][0]
    assert text[m["start"]:m["end"]] == "olanzapine"


def test_scope_key_matches_java():
    # HttpMedSpacyClientTest asserts the same value for the same scope
    key = A.scope_key([A.Concept(id="b", name="B", synonyms=["y", "x"]), A.Concept(id="a", name="A")])
    assert key == "1052e1d1d2cbba4fd158c0e04d128ffdce6842428ade6b2566598c65c6cfc7de"


def test_psychiatric_phrasings_from_sample_notes():
    cases = {
        "No improvement in positive symptoms on olanzapine.": set(),           # outcome, not negation
        "He has not been taking his olanzapine regularly.": set(),             # adherence, not negation
        "No side effects on olanzapine.": set(),
        "Discussed side effects of olanzapine with him.": set(),
        "Discussed clozapine; patient wishes to think about it.": {"hypothetical"},
        "He declined clozapine at this stage.": {"negated"},
        "Was on olanzapine 3 years ago.": {"historical"},
        "Not on olanzapine.": {"negated"},
    }
    for text, flags in cases.items():
        got = run(text)
        assert len(got) == 1 and got[0][2] == flags, (text, got)


SULPIRIDE = CONCEPTS + [{"id": "sulpiride", "name": "Sulpiride", "synonyms": ["Dolmatil"]}]


def flags(text):
    r = client.post("/extract", json={"scope_key": "sulp", "text": text, "concepts": SULPIRIDE})
    return [(m["text"], {k for k in ("negated", "hypothetical", "historical", "family") if m[k]}) for m in r.json()["mentions"]]


def test_wondering_asking_and_queried_mentions_are_hypothetical():
    for text in ["Was wondering if Sulpiride could be better as he had tried it once.",
                 "He asked whether he could go back on sulpiride.", "Keen to try sulpiride.",
                 "Interested in trying sulpiride.", "Sulpiride could be an option.", "Query sulpiride.", "?sulpiride",
                 "Not sure whether sulpiride would suit him.", "Dad asked about sulpiride."]:
        assert flags(text) == [(flags(text)[0][0], {"hypothetical"})], text


def test_directional_cues_do_not_reach_back_to_current_medication():
    for text in ["Continues on sulpiride 200mg bd, wondering if it is helping.",
                 "Sulpiride 200mg bd, asked about side effects.", "Started sulpiride 200mg bd today, keen to try it."]:
        assert flags(text)[0][1] == set(), text


def test_relative_speaking_or_present_is_not_family_history():
    assert flags("Mum reports he is taking his sulpiride.")[0][1] == set()
    assert flags("Seen with his mother, who is worried about sulpiride.")[0][1] == set()
    assert "family" in flags("His brother takes sulpiride.")[0][1]
    assert "family" in flags("Mother's sulpiride was stopped.")[0][1]


HISTORY = [{"id": x.lower(), "name": x, "synonyms": []} for x in
           ["Citalopram", "Olanzapine", "Aripiprazole", "Clozapine", "Sertraline", "Haloperidol", "Lithium"]]


def hist_flags(text):
    r = client.post("/extract", json={"scope_key": "hist", "text": text, "concepts": HISTORY})
    return [(m["text"], {k for k in ("negated", "hypothetical", "historical") if m[k]}) for m in r.json()["mentions"]]


def test_treatment_history_list_and_one_current_mention():
    text = ("According to her notes she has been treated with Citalopram, Olanzapine and Aripiprazole only over the years.  "
            "She is currently on 2.5 mg Aripiprazole mane and was previously on 5 mg but felt that dose made her more unwell.  "
            "She had previously been on Olanzapine up to 22.5 mg daily, however, she said this at that dose had caused excess sedation.")
    assert [f for _, f in hist_flags(text)] == [{"historical"}, {"historical"}, {"historical"}, set(), {"historical"}]


def test_present_tense_cues_keep_only_their_own_medication_current():
    assert hist_flags("Previously on olanzapine, currently on clozapine.") == [("olanzapine", {"historical"}), ("clozapine", set())]
    assert hist_flags("He was previously on olanzapine but is now on clozapine.") == [("olanzapine", {"historical"}), ("clozapine", set())]
    assert hist_flags("Has been on clozapine for 3 years.") == [("clozapine", set())]
    assert hist_flags("She remains on lithium, which she has taken over the years.") == [("lithium", set())]
    assert hist_flags("He is on the ward and previously took olanzapine.") == [("olanzapine", {"historical"})]
    assert hist_flags("Not currently on clozapine.") == [("clozapine", {"negated"})]


def test_past_time_frames_make_the_clause_historical():
    assert hist_flags("She stated that at the end of last year she tried to reduce her Citalopram.") == [("Citalopram", {"historical"})]
    assert hist_flags("In 2019 he was switched from olanzapine to aripiprazole.") == [("olanzapine", {"historical"}), ("aripiprazole", {"historical"})]
    assert hist_flags("Started olanzapine 2 weeks ago, tolerating it well.") == [("olanzapine", set())]
    assert hist_flags("She is currently on sertraline 100mg, which was started last year.") == [("sertraline", set())]
    assert hist_flags("Last year she stopped her clozapine but she is now on olanzapine.") == [("clozapine", {"historical"}), ("olanzapine", set())]


VOCAB = json.load(open(os.path.join(os.path.dirname(__file__), "vocab.json")))
FX = [{"id": x.lower(), "name": x, "synonyms": []} for x in ["Olanzapine", "Clozapine", "Risperidone", "Aripiprazole", "Haloperidol", "Lithium"]]


def fx(text):
    r = client.post("/extract", json={"scope_key": "findings", "text": text, "concepts": FX, "vocab": VOCAB}).json()
    drugs = [(m["text"], {k for k in ("negated", "hypothetical", "historical", "family") if m[k]}) for m in r["mentions"]]
    finds = [(f["kind"], f["value"], {k for k in ("negated", "hypothetical", "historical", "family", "uncertain") if f[k]})
             for f in r["findings"]]
    return drugs, finds


def test_side_effects_and_response_with_context():
    assert fx("She denies weight gain on olanzapine.") == ([("olanzapine", set())], [("side_effect", "Weight gain", {"negated"})])
    assert fx("Has not improved on risperidone.") == ([("risperidone", set())], [("response", "NONE", set())])
    assert fx("If no response consider clozapine.")[1] == [("response", "NONE", {"hypothetical"})]
    assert fx("Mother had sedation on olanzapine.")[1] == [("side_effect", "Sedation", {"family"})]
    assert fx("?akathisia since starting aripiprazole.")[1] == [("side_effect", "Akathisia", {"hypothetical"})]
    assert fx("Previously had tardive dyskinesia on haloperidol.")[1] == [("side_effect", "Tardive dyskinesia", {"historical"})]


def test_a_side_effect_said_to_have_settled_or_resolved_is_no_longer_present():
    # finding_context in rules.json: for side effects only
    assert fx("Since stopping olanzapine the sedation has settled.")[1][0] == ("side_effect", "Sedation", {"negated", "historical"})
    assert fx("Akathisia has subsided since aripiprazole was lowered.")[1] == [("side_effect", "Akathisia", {"negated"})]
    drugs, finds = fx("Sedation settled but the tremor persists on haloperidol.")
    assert ("side_effect", "Sedation", {"negated"}) in finds and ("side_effect", "Tremor", set()) in finds
    assert drugs == [("haloperidol", set())]
    # never the drug, nor a response phrase
    drugs, finds = fx("Remains on clozapine 400mg, settled.")
    assert drugs == [("clozapine", set())] and finds == [("response", "GOOD", set())]
    assert fx("Mental state settled on olanzapine.") == ([("olanzapine", set())], [("response", "GOOD", set())])
    assert fx("Weight gain on olanzapine remains unresolved.")[1] == [("side_effect", "Weight gain", set())]


def test_a_finding_going_away_does_not_negate_the_drug():
    # medSpaCy's own "resolved" cues (not_for_drugs in rules.json)
    drugs, finds = fx("The tremor resolved after haloperidol was reduced.")
    assert drugs == [("haloperidol", set())] and finds == [("side_effect", "Tremor", {"negated"})]
    drugs, finds = fx("Since stopping olanzapine the sedation has now resolved.")
    assert drugs == [("olanzapine", {"historical"})] and finds[0] == ("side_effect", "Sedation", {"negated", "historical"})
    assert fx("No haloperidol given.")[0] == [("haloperidol", {"negated"})]          # ordinary negation still applies


def test_a_semicolon_ends_a_cue():
    assert run("Since stopping olanzapine; clozapine started.") == \
        [("olanzapine", "olanzapine", {"historical"}), ("clozapine", "clozapine", set())]
    assert run("No aripiprazole; olanzapine continued.") == \
        [("aripiprazole", "aripiprazole", {"negated"}), ("olanzapine", "olanzapine", set())]


def test_a_side_effect_naming_a_drug_does_not_hide_the_drug():
    drugs, finds = fx("Lithium toxicity in 2019.")
    assert drugs == [("Lithium", {"historical"})] and finds == [("side_effect", "Lithium toxicity", {"historical"})]


def test_without_a_vocabulary_there_are_no_findings():
    r = client.post("/extract", json={"scope_key": "no-vocab", "text": "Sedation on olanzapine.", "concepts": FX}).json()
    assert r.get("findings") is None and len(r["mentions"]) == 1


def test_drugs_under_an_allergy_heading_are_historical():
    for text, drug in (("b) Allergies and/or side effects\nDrug allergies: Olanzapine - EPSE", "Olanzapine"),
                       ("Adverse drug reactions:\nOlanzapine - weight gain", "Olanzapine"),
                       ("Drug allergies: Zyprexa", "Zyprexa")):
        assert run(text) == [(drug, "olanzapine", {"historical"})], text


def test_a_state_since_an_earlier_stop_is_historical():
    assert run("Back pain made worse by weight gain since stopping Olanzapine injection program.") == \
        [("Olanzapine", "olanzapine", {"historical"})]
    assert run("Relapsed after coming off olanzapine and needed a brief admission.") == \
        [("olanzapine", "olanzapine", {"historical"})]
    assert run("Olanzapine stopped today because of weight gain.") == [("Olanzapine", "olanzapine", set())]
    assert run("Sedation persists despite stopping olanzapine.") == [("olanzapine", "olanzapine", {"historical"})]


def test_a_request_to_try_and_a_drug_named_in_discussion_are_hypothetical():
    # a request to stop is left current here; MedTrajectory changes its action to a mention
    assert run("Requesting to stop olanzapine and try aripiprazole. She noted a side effect also associated with clozapine.") == [
        ("olanzapine", "olanzapine", set()), ("aripiprazole", "aripiprazole", {"hypothetical"}),
        ("clozapine", "clozapine", {"hypothetical"})]
    assert run("Unlike olanzapine, aripiprazole has not caused weight gain.") == [
        ("olanzapine", "olanzapine", {"hypothetical"}), ("aripiprazole", "aripiprazole", set())]
    assert run("Weight gain associated with olanzapine was discussed.") == [("olanzapine", "olanzapine", {"hypothetical"})]


def test_typographic_apostrophes_negate_like_plain_ones():
    assert run("She doesn\u2019t take olanzapine.") == [("olanzapine", "olanzapine", {"negated"})]


def test_a_labelled_side_effect_the_vocabulary_lacks_is_an_other_finding():
    r = client.post("/extract", json={"scope_key": "findings", "text": "Developed one side effect (blood dyscrasia) on olanzapine.",
                                      "concepts": FX, "vocab": VOCAB}).json()
    other = [f for f in r["findings"] if f["value"] == "OTHER"]
    assert [(f["text"], f["negated"]) for f in other] == [("blood dyscrasia", False)]
    assert r["findings"][0]["start"] == "Developed one side effect (".__len__()


def test_pieces_cover_the_text_and_end_at_natural_breaks():
    text = ("Para one has a sentence. And another one.\n\n" * 50) + ("word " * 400) + "end"
    ps = list(A.pieces(text, 300))
    assert "".join(p for _, p in ps) == text                       # nothing lost or repeated
    assert all(len(p) <= 300 for _, p in ps)
    assert all(text[o:o + len(p)] == p for o, p in ps)              # offsets are positions in the whole text
    assert ps[0][1].endswith("\n\n")                                # a blank line where there is one
    assert all(p.endswith(" ") for _, p in ps[:-1] if "\n" not in p)  # otherwise a space, never mid-word
    assert list(A.pieces("short", 300)) == [(0, "short")]


def test_a_note_over_the_limit_is_read_in_pieces_with_the_same_results(monkeypatch):
    para = ("Past psychiatric history: treated with Olanzapine.\n\nPlan: consider clozapine. "
            "Denies taking zyprexa. Mother was on clozapine.\n\n")
    text = para * 40
    whole = client.post("/extract", json={"scope_key": KEY, "text": text, "concepts": CONCEPTS}).json()["mentions"]
    monkeypatch.setattr(A, "LONG_NOTE_CHARS", 1000)
    monkeypatch.setattr(A, "PIECE_CHARS", 500)
    split = client.post("/extract", json={"scope_key": KEY, "text": text, "concepts": CONCEPTS}).json()["mentions"]
    assert len(list(A.pieces(text, 500))) > 1
    assert split == whole
    assert all(text[m["start"]:m["end"]] == m["text"] for m in split)


def test_findings_of_a_split_note_keep_their_positions(monkeypatch):
    para = "Sedation on olanzapine, now improved.\n\nDenies weight gain on clozapine.\n\n"
    text = para * 30
    body = {"scope_key": "findings-split", "text": text, "concepts": FX, "vocab": VOCAB}
    whole = client.post("/extract", json=body).json()
    monkeypatch.setattr(A, "LONG_NOTE_CHARS", 1000)
    monkeypatch.setattr(A, "PIECE_CHARS", 400)
    split = client.post("/extract", json=body).json()
    assert split == whole
    assert split["findings"] and all(text[f["start"]:f["end"]] == f["text"] for f in split["findings"])


def test_notes_up_to_the_long_note_limit_are_read_whole(monkeypatch):
    calls = []
    real = A.pieces
    monkeypatch.setattr(A, "pieces", lambda text, limit: calls.append(limit) or real(text, limit))
    monkeypatch.setattr(A, "LONG_NOTE_CHARS", 1000)
    monkeypatch.setattr(A, "PIECE_CHARS", 300)
    run("Started olanzapine. " * 50)            # exactly 1,000 characters: whole
    run("Started olanzapine. " * 51)            # 1,020: in pieces
    assert calls == [1000, 300]
