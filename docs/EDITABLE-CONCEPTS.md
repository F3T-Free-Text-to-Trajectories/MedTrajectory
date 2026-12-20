# Editable side effects and outcomes (scoping)

Status: **phases 1–3 implemented** (20 Dec 2026): the vocabulary is in Postgres, extraction reads it, and
administrators edit it on *Ontology → Side effects* and *Responses*. Phases 4 (re-extract notes read with an older
vocabulary) and 5 (preview) are not built. All decisions in section 9 were made on 20 Dec 2026. Sections 10 and 11
record what was built.

## 1. Goal

Side effects and outcomes (treatment response first) become Postgres-backed concepts, managed like medications,
so that all three concept kinds work the same way in the concept dictionary. The concepts MedTrajectory ships with
are **system concepts**: they cannot be deleted. Administrators make **system-wide** changes: add side effects, and
add or edit the phrases (synonyms) that detect side effects and responses.

## 2. Today

| | Medications | Side effects | Response (and other outcomes) |
|---|---|---|---|
| Source of truth | Postgres (`medication_concept`, `concept_synonym`), seeded from a file | Code: `ClinicalLexicons.SIDE_EFFECTS`, 30 labels with regex patterns | Code: enum `ResponseCategory` (GOOD, PARTIAL, NONE, WORSENING) + `ClinicalLexicons.RESPONSES` patterns |
| Who changes it | Administrators, *Ontology* page | A developer, then a release | A developer, then a release |
| How extraction gets it | Per project scope, fetched by the extraction service and cached by scope version | Compiled into the rules extractor; sent to medSpaCy with each scope; used to normalise the LLM's names | Same as side effects; the LLM prompt names the four values |
| Dictionary | `concept` rows synced from the table | `concept` rows generated from the lexicon at start-up | `concept` rows generated from the enums |

What uses the lists, so must read the database instead:

- **Rules extractor** (`RuleBasedMedicationExtractor`, `OtherSideEffects`, `PostStopEffects`): side-effect and
  response matching.
- **medSpaCy**: already receives both vocabularies as `{value, regex}` entries with each request, keyed by a hash,
  so no change to the Python service is needed.
- **LLM extractor**: maps the model's side-effect names onto the vocabulary (`LlmMedicationExtractor`); the prompt
  lists the response values.
- **Dictionary and FHIR** (`DictionaryService`, `ConceptIds`): generate side-effect and outcome concepts.

The **logic** attached to response values stays in code: `isInadequate()` (NONE, WORSENING) drives treatment
failure, treatment resistance, the INEFFECTIVE stop reason and relapse after non-adherence (`MedicationEpisode`,
`TrajectoryBuilder`, `PostStopEffects`, both extractors).

## 3. Proposal in one paragraph

A new **vocabulary** in Postgres holds side effects and response categories, each with its phrases. System
entries and their built-in patterns are seeded from the current code and refreshed on every release; admin
entries and admin phrases are kept as they are. The API serves the whole vocabulary to the extraction service
with a **vocabulary version**, like a project's scope. Extractors build their matchers from it at run time instead
of from static lists. A change applies to notes extracted from then on; each note records the vocabulary version
it was read with, and the *Data & pipeline* page shows how many notes predate the current version, with the
existing *Re-extract* button.

## 4. Data model (additive; Hibernate auto-update)

| Table | Columns |
|---|---|
| `vocabulary_concept` | `id` (the dictionary concept ID: the side-effect slug `weight_gain`, or `response:partial`), `kind` (SIDE_EFFECT, RESPONSE), `label`, `definition`, `system` (true = shipped, undeletable), `active`, `behaves_as` (RESPONSE only; unused until new categories are allowed, D4), `created_by`, `updated_at` |
| `vocabulary_phrase` | `id`, `concept_id`, `text`, `kind` (PATTERN = built-in regex, read-only; PHRASE = plain text added by an admin), `system`, `active`, `created_by`, `created_at` |
| `vocabulary_state` | one row: `version`, raised by every change, and `changed_at` |

- The existing `concept` table (dictionary) is synced from `vocabulary_concept`, as it is from `medication_concept`
  today, so mappings, releases and the FHIR CodeSystems pick up admin concepts with no further change.
- **Seeding.** On start-up the API upserts system concepts and built-in patterns from the code (the code stays the
  seed and the fallback, as the medication seed file is). A system pattern the code no longer has is marked
  inactive, never deleted. Admin rows are never touched by seeding.
- `ConceptIdsTest` keeps guarding the **system** IDs; admin IDs are checked at creation instead (D6).

## 5. What administrators can do

| | System side effect | Admin side effect | System response category |
|---|---|---|---|
| Add phrases | yes | yes | yes |
| Remove a phrase | admin-added phrases only; built-in patterns can be **switched off**, not removed (D2) | yes: dictionary releases do not hold phrases, so a phrase is removed outright (the audit log keeps its text) | as system side effect |
| Edit the label | no: the label is stored on every mention | before any note or release uses it (D5); its id stays the one made from the first label | no |
| Edit the definition | yes | yes | yes |
| Deactivate | no (D3) | yes | no |
| Delete | no | only if never used in a note or a release | no |
| Add a new one | — | yes | no, not in the first version (D4) |

**Phrases are plain text** (D1): matched case-insensitively on word boundaries, with flexible spacing and an
optional plural "s". Admins never write regular expressions; the built-in patterns stay regexes, shown read-only.

**Safeguards on save**, so one bad phrase cannot damage extraction for every project:
- at least 3 characters; not a stop word; not already a phrase of another concept (rejected, naming it);
- not a medication name or synonym in the ontology (it would turn drugs into side effects);
- a phrase is checked against the other kind: a response phrase that is also a side-effect phrase is rejected;
- optional **preview** before saving (D8): how many notes in a chosen project the phrase matches, with a few
  sentences, shown in the app only to users who can already read that project's notes.

Every change is written to the audit log (who, what, before and after).

## 6. How extraction picks up a change

1. The API raises the vocabulary version; it is added to every note event, like `scopeVersion`.
2. The extraction service caches the vocabulary by version (`GET /internal/vocabulary`), refreshed when an event
   carries a newer version or after the TTL, as `ScopeCache` does.
3. `Lexicon` objects are built from it once per version: the rules extractor, `OtherSideEffects` and
   `PostStopEffects` take the vocabulary as a parameter instead of reading `ClinicalLexicons` statics; medSpaCy gets
   the same entries it gets now (its cache key already includes the vocabulary hash); the LLM extractor normalises
   names against it.
4. The note records `vocabularyVersion` beside its extractor label, so any result can be traced to the vocabulary
   that produced it.

**Existing results do not change** until notes are re-extracted. The *Data & pipeline* page gains a line such as
"1,240 notes were extracted with an older vocabulary" and the re-extract selection gains that set (D7).

## 7. Response and other outcomes

The four response categories stay system concepts, because the trajectory logic depends on them (section 2).
Admins can add phrases to each, but not new categories in the first version (D4). If that is allowed later, each new
category must say which existing category it **behaves as** for the logic (e.g. "minimal response" behaves as NONE), so no rule
has to change, and the LLM prompt lists the active categories with their definitions.

Stop reasons and after-stop types are decided mostly by logic (causal phrases, the action, the response), not by
a phrase list, so they stay code-defined in this work; they become read-only `vocabulary_concept` rows for
uniformity (D9).

## 8. Phases

| Phase | Content | Check |
|---|---|---|
| 1. Vocabulary in Postgres | Tables, seeding from code, `/api/vocabulary` (read), sync into `concept`. Extraction unchanged. | Seeded vocabulary equals the code lists; dictionary unchanged. |
| 2. Extraction reads it | `/internal/vocabulary`, versioned cache, extractors built from it, `vocabularyVersion` on notes. | Every existing extraction test passes with the seeded vocabulary; results on the demo data are identical. |
| 3. Admin editing | *Ontology → Side effects* and *Responses* tabs: add concepts and phrases, switch off, safeguards, audit. | A phrase added in the UI is found by all three extraction types after re-extraction. |
| 4. Re-extract support | Count and select notes on an older vocabulary. | |
| 5. Preview (optional) | Match counts and sample sentences per project. | |

Phases 1–2 change no result; phase 3 is the first that lets results change, and only by an admin's action.

## 9. Decisions needed

| | Question | Decision |
|---|---|---|
| D1 | Phrases as plain text, or may admins write regular expressions? | **Decided 20 Dec 2026:** plain text. |
| D2 | May admins switch off a built-in pattern (e.g. "stable" as a good response)? | **Decided 20 Dec 2026:** yes, switch off (reversible), never delete. |
| D3 | May admins deactivate a system side effect? | **Decided 20 Dec 2026:** no. |
| D4 | May admins add new response categories? If yes, each must behave as one of the four. | **Decided 20 Dec 2026:** not in the first version; phrases only. |
| D5 | May an admin side effect's label be edited after creation? | **Decided 20 Dec 2026:** only before any note uses it; afterwards deactivate and add a new one, recorded as replaced-by in the dictionary. |
| D6 | Admin concept IDs: generated from the label (`side_effect:hypersalivation`) like system ones? | **Decided 20 Dec 2026:** yes. |
| D7 | After a change, re-extract automatically, or leave it to project owners? | **Decided 20 Dec 2026:** leave it to owners, with the count shown. |
| D8 | Include the preview (phase 5)? | **Decided 20 Dec 2026:** later. |
| D9 | Stop reasons and after-stop types: read-only concepts now, editable later? | **Decided 20 Dec 2026:** read-only now. |
| D10 | Who edits: admins only, or mapping reviewers too? | **Decided 20 Dec 2026:** admins only. |

## 10. What was built (phases 1 and 2)

- **API** (`api-service/.../vocabulary/`): tables `vocabulary_concept`, `vocabulary_phrase`, `vocabulary_state`;
  seeding at start-up (before the demo project queues notes) that adds missing system concepts and patterns, keeps
  the code's order, switches off what the code dropped, never re-activates a pattern and never touches admin rows;
  `GET /api/vocabulary` (read-only list); `GET /internal/vocabulary` (service token) for the extraction service;
  the vocabulary version on every note event; the dictionary adds any vocabulary concept the code does not define.
- **Core**: `Vocabulary` (the side-effect and response lexicons, built once per version; `BUILT_IN` is the code's),
  passed to `MedicationExtractor.extract(note, scope, vocabulary)`; the rules extractor and `OtherSideEffects` match
  with it. `Vocabulary.phraseRegex` turns an admin's plain phrase into a pattern (for phase 3).
- **Extraction service**: `VocabularyCache` (fetched per version, refreshed on a newer event version or after the
  scope TTL; an older API without the endpoint gives the built-in vocabulary); the medSpaCy, LLM and hybrid
  extractors use it; medSpaCy's scope key includes a hash of the vocabulary's content, so a changed vocabulary is
  sent again; each note records `vocabularyVersion` (indexed in OpenSearch, for phase 4).
- **Still read from the code** at the end of phase 2 (switched in phase 3, section 11): `ConceptIds.sideEffectOrNull`
  (mapped exports and FHIR) and the lexical proposals in `DictionaryService.termsOf`. While the vocabulary equals the
  code's, they agree.

**Checks.** All Java tests pass. New: the rules extractor gives identical mentions on all 2,097 sample notes with the
code's lists and with the same terms rebuilt as a deployment vocabulary; an added phrase turns "Other: persistent
hiccups" into the added side effect; seeding is idempotent and respects admin rows; the extraction service records
the vocabulary version; medSpaCy gets a changed vocabulary again while the seeded one keeps the existing scope key.

**Performance** (2 CPU cores, Java 21; baseline = the code before this change, each run in its own JVM, 3 warm-up
and 8 measured passes, 3 alternating rounds):

| | Baseline | New |
|---|---|---|
| Rules extraction, 2,097 demo notes (mean per pass, 3 rounds) | 847, 842, 874 ms | 911, 808, 915 ms |
| Best pass | 818, 820, 843 ms | 799, 787, 851 ms |
| Two 100,000-character notes (mean per pass) | 638, 623, 621 ms | 631, 594, 614 ms |
| Mentions found | 2,906 / 2,498 | 2,906 / 2,498 |

The differences are within run-to-run noise: matching does the same work, because the lexicons are compiled once
per vocabulary version, as before at class loading. Costs the design adds, all one-off (measured on H2 in memory,
so indicative): first seeding 0.8 s at the first start, about 40 ms at later starts; building a snapshot about 7 ms;
the extraction service downloads 9 KB and parses and compiles it in under 1 ms (about 10–20 ms on a cold JVM), once
per version or every 5 minutes (`scopeTtl`). Per note, the only addition is a cache check and one more field on the
note's update. medSpaCy and the LLM do the same work as before (the payload sent to medSpaCy is the same).

## 11. What was built (phase 3)

- **API** `VocabularyAdminService` and admin-only endpoints under `/api/vocabulary`: add a side effect
  (`POST /side-effects`, label, definition, at least one phrase), edit a concept (`PUT /concepts/{id}`: definition;
  label of an added side effect until used), deactivate or reactivate an added side effect
  (`PUT /concepts/{id}/active`), delete an unused added side effect (`DELETE /concepts/{id}`), add a phrase to any
  concept (`POST /concepts/{id}/phrases`), switch a phrase or built-in pattern off or on
  (`PUT /phrases/{id}/active`), remove an added phrase (`DELETE /phrases/{id}`). Each change raises the vocabulary
  version, keeps the concept dictionary's copy in step (label, definition, ACTIVE/DEPRECATED) and is audited
  (`VOCABULARY_*` actions, with before and after).
- **"Used"** means any mention in any project records the side effect's label, or a dictionary release includes it.
  A used side effect cannot be renamed or deleted, only deactivated; one with terminology mappings cannot be deleted.
- **Safeguards**: phrases need 3+ characters and a letter, are not common words, contain no medication name or
  synonym, and are not already found by another active concept's phrase or pattern (side effect or response, in
  either direction for plain phrases). A built-in pattern cannot be switched back on while it would find a phrase an
  administrator has since given another concept. Labels need 3+ characters, are unique among active side effects,
  and may not start with "Other" (kept for unlisted findings).
- **The code's lists are no longer read** outside seeding: mapped exports and FHIR look side effects up by label in
  the dictionary release (or, with no release chosen, the live vocabulary), and lexical mapping proposals use the
  vocabulary's plain phrases.
- **UI** (`frontend/src/pages/Vocabulary.jsx`): two tabs listing each concept with its phrases (built-in patterns in
  code font, with a switch; added phrases removable); "+ Phrase" per row, with refusals shown on the row; add, edit,
  deactivate and delete for added side effects. Everyone signed in can read; only administrators see the controls.

**Checks.** API tests cover each rule above (`VocabularyAdminServiceTest`). Against Postgres with the real API: a side
effect added, phrases added to a side effect and a response, "stable" switched off, an added side effect renamed;
refused as expected: a phrase another side effect finds, one with a medication name, removing a built-in pattern,
deactivating a built-in concept; `/internal/vocabulary` served the changed terms at the new version and refused calls
without the service token; every change was in the audit log.

