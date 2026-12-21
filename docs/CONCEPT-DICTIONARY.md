# Concept dictionary: design

Status: implemented (phases 1–6), behind two feature flags that are off by default (section 8). This document describes how MedTrajectory gains a concept dictionary whose concepts are mapped to
reference standards, open by default, and how it is added without changing what MedTrajectory extracts. Licensed
standards are covered in Appendix A.

## 1. Principles

1. **Open by default.** The dictionary, its mappings and every release are built on openly licensed standards and are
   published under an open licence, so others can cite, reuse and improve them. Nothing in an open release depends on a
   licensed terminology.
2. **Stable internal IDs.** MedTrajectory keeps its own concept IDs (`olanzapine`, `weight_gain`, `response:partial`).
   Extraction, trajectories, exports and stored mentions refer to these. An ID is never renamed or reused: a concept is
   deprecated and replaced.
3. **Mapping never changes extraction.** Mappings are applied after extraction, when concepts are shown or exported.
   Adding or changing a mapping needs no re-extraction, and cannot change an episode, a pattern or a count.
4. **Licensed content never enters the repository.** Importers are code; terminology content is loaded at each site
   from that site's own download.
5. **Reproducible.** Every mapped output records the dictionary version, each terminology release and each mapping-set
   version it used.

## 2. What exists today

| Kind | Where it lives | Identity |
|---|---|---|
| Medications | `medication_concept` table (seeded from `ontology/psychotropics.json`, 54 concepts), managed on the *Medication ontology* page | stable slug, with drug class, sub-class, ATC code and synonyms |
| Side effects | `ClinicalLexicons.SIDE_EFFECTS` (30 labels with match patterns), plus labelled "Other: …" findings | the display label, stored as `sideEffects.name` on each mention |
| Response | `ResponseCategory` enum: GOOD, PARTIAL, NONE, WORSENING | enum name |
| Stop reason | `DiscontinuationReason` enum: ADVERSE_EFFECT, INEFFECTIVE, NON_ADHERENCE, PATIENT_CHOICE, UNKNOWN | enum name |
| Certainty, action, adherence | `Certainty`, `MedicationAction`, `Adherence` enums | enum name |
| After a stop | `AfterStopFinding.Kind`: SIDE_EFFECT_RESOLVED, SIDE_EFFECT_PERSISTED, RELAPSE, IMPROVEMENT, DISCONTINUATION_SYMPTOMS, NEW_EFFECT | enum name |

These are the dictionary's sources: its side-effect and outcome concepts are generated from the lexicon and the
enums, and its medication concepts mirror the medication list.

## 3. The dictionary

### 3.1 Concept kinds

| Kind | ID form | Seeded from |
|---|---|---|
| `MEDICATION` | existing slug, e.g. `clozapine` | `medication_concept` (unchanged) |
| `SIDE_EFFECT` | slug of today's label, e.g. `weight_gain`, `dizziness_hypotension` | `ClinicalLexicons.SIDE_EFFECTS` |
| `OUTCOME` | `<value set>:<value>`, e.g. `response:partial`, `stop_reason:ineffective`, `after_stop:discontinuation_symptoms` | the enums above |

A side-effect concept keeps today's label as its display label, so mentions already stored (which hold the label) resolve
to the concept by label at read time. No stored mention is rewritten and nothing is re-indexed. "Other: …" findings stay
as text; they feed a review queue (section 5) and are never mapped automatically.

### 3.2 Data model (Postgres, additive)

| Table | Holds |
|---|---|
| `concept` | id, kind, label, definition, value set (outcomes), status (active, deprecated), replaced_by, added_in (dictionary version) |
| `code_system` | id (`HP`, `MONDO`, `CHEBI`, `DMD`), name, FHIR system URI, IRI prefix, the kind it maps, licence, open (yes or no), loaded release, code count |
| `terminology_code` | system, code, label, synonyms, parent codes (enough to find, show and browse; the full ontology stays in the download) |
| `concept_mapping` | concept, system, code, code label, predicate (SKOS: exact, close, broad, narrow, related), justification (SEMAPV), status (proposed, approved, rejected), system release, author, reviewer, comment, created and reviewed dates |
| `dictionary_release` | version, date, author, notes, DOI once published, and a JSON snapshot of the concepts, code systems and approved mappings it froze |
| `project.dictionary_version` | the release a project's mapped and FHIR exports use; a project moves to a new release deliberately |
| `app_user.mapping_reviewer` | whether a user may approve or reject mappings |

Medication concepts stay in `medication_concept`; `concept` holds a row for each, kind `MEDICATION`, kept in step when
a medication is added or renamed, so all three kinds can be mapped and released the same way. The existing
`concept_synonym` table belongs to medications and is unchanged; side-effect synonyms stay in the lexicon, and the
label matching that proposes mappings also uses the lexicon's plain-word cues.

A release is stored as a snapshot rather than as references to live rows, so a project's mapped exports give the same
codes for as long as it uses that release, however the dictionary changes afterwards.

## 4. Open vocabulary bindings

| Area | Standard | Licence and conditions | Use |
|---|---|---|---|
| Medication identity (UK) | dm+d | Open Government Licence; a TRUD account is needed to download | ingredient-level identity, products, brands, synonyms |
| Drug class | ChEBI roles (e.g. `CHEBI:35476` antipsychotic agent) | open; confirm the exact terms before the first release | class membership in an open release |
| Drug class (reference) | ATC | WHO Collaborating Centre terms: attribution; no commercial copying or distribution; no changes | ATC code kept on each medication concept with attribution; the ATC index itself is never redistributed |
| Side effects (signs, symptoms) | HPO | HPO licence: acknowledge and cite; HPO itself not modified | `SIDE_EFFECT` mappings |
| Drug-induced conditions | Mondo | CC BY 4.0 | `SIDE_EFFECT` concepts that are diagnoses (e.g. tardive dyskinesia, neuroleptic malignant syndrome) |
| Adverse-event typing (optional) | OAE | confirm the licence before use | grouping of adverse events |
| Outcomes | MedTrajectory value sets, aligned with ICH E2B(R3) reaction outcome and action taken | published by the project (CC BY 4.0) | `OUTCOME` concepts, with alignment notes to E2B and FHIR AdverseEvent |

Attribution for every bound standard is kept in `docs/TERMINOLOGY-ATTRIBUTION.md`, shown in the application's
*About* page and included in each release.

## 5. Lifecycle

1. **Propose.** A pack suggests candidate codes by matching labels and synonyms against the loaded terminology; an
   editor can also add one by hand. A candidate starts as `proposed`.
2. **Review.** A clinician-researcher with the reviewer role approves or rejects it, with a predicate and justification.
   Approved mappings are visible in exports only after a release.
3. **Release.** A dictionary release freezes concepts and approved mappings under a version (major for a removed or
   replaced concept, minor for added concepts or mappings, patch for label fixes). The open release is published as:
   - `concepts.tsv` (id, kind, label, definition, status),
   - one SSSOM mapping set per open standard,
   - attribution and licence files,

   deposited with a DOI (GitHub release archived on Zenodo).
4. **Upstream.** A concept with no good match in HPO or Mondo becomes a term request on that ontology's public tracker,
   linked from the concept, and the local concept stays until the term exists.
5. **"Other" findings.** Recurring "Other: …" descriptors are listed with counts (suppressed below the project's
   threshold) for an editor to turn into a new concept or a synonym of an existing one.

## 6. Use in MedTrajectory

- **Medication ontology page:** tabs for *Medications* (unchanged), *Concepts* (read-only, always shown), and, with
  mappings switched on, *Mappings* (load a terminology file, propose mappings, review them, add one by hand) and
  *Releases* (cut a release, add its DOI, download the open release or the FHIR package).
- **Project settings:** the project's dictionary release (owners).
- **Exports:** with a release chosen, `/export/{kind}.csv?map=<system>` returns a `.zip` holding the CSV and a
  `manifest.json`. Every existing column is copied unchanged, in its place; the new columns come after it. A concept
  column gets `<system>_code`, `<system>_label` and `<system>_match` (`concept_id` → `dmd_code`, `from_concept_id` →
  `from_dmd_code`, `first_antipsychotic` → `first_antipsychotic_dmd_code`); a "|"-separated list gets one
  `<column>_<system>_codes` column in the same order, with an empty entry where a concept has no mapping
  (`side_effects` → `side_effects_hp_codes`). Each concept's preferred approved mapping is used: exact, then close,
  narrow, broad, related. The last column is `dictionary_version`. The manifest records the MedTrajectory version, the
  dictionary release, the terminology and its release, and the rule above. Without `map=`, an export is exactly as
  before: it goes through the same code, untouched.
- **Extraction:** unchanged. medSpaCy and the rules keep their vocabularies in code; `ConceptIdsTest` keeps them and
  the dictionary in step (section 8).

## 7. FHIR representation and export

HL7 FHIR is not another vocabulary to map to. It is the standard format for publishing the dictionary and for
exchanging the results built on it. The FHIR specification is dedicated to the public domain (CC0 1.0), so it adds no
licence conditions to an open release. MedTrajectory targets **FHIR R4 with the HL7 UK Core profiles**, which NHS
England endorses and which already use dm+d for medicines. CSV and SSSOM stay the primary research outputs; FHIR is for
interoperability with health-IT systems and other sites.

### 7.1 The dictionary as FHIR terminology resources

Each dictionary release is also published as FHIR resources, generated from the same tables as the SSSOM sets, so the
two can never disagree:

| Dictionary content | FHIR resource |
|---|---|
| MedTrajectory concepts | one `CodeSystem` per kind (`medtrajectory-medication`, `medtrajectory-side-effect`, `medtrajectory-outcome`), version = dictionary release, with each concept's status and replacement |
| Outcome value sets (`response`, `stop_reason`, `after_stop`) | one `ValueSet` each |
| Approved open mappings (HPO, Mondo, dm+d, ChEBI) | one `ConceptMap` per target system. R4 equivalence: `exactMatch` → equivalent, `broadMatch` → wider, `narrowMatch` → narrower, `closeMatch` and `relatedMatch` → relatedto (R4 has no close match); the SKOS predicate is kept in each target's comment, so nothing is lost |
| Observation types used by the export (treatment response, finding after a stop) | a small `medtrajectory-observation-type` CodeSystem |

Canonical URLs are `<base>/CodeSystem/<id>`, `<base>/ValueSet/<id>` and `<base>/ConceptMap/<id>`, where the base is
the `FHIR_CANONICAL_BASE` setting. It defaults to a clearly marked `https://example.org/medtrajectory` placeholder,
which must be replaced with a permanent URL the project controls before the first public release, and never changed
after it. A release cut with the placeholder logs a warning.

Target system URIs: HPO `http://human-phenotype-ontology.org` and Mondo `http://purl.obolibrary.org/obo/mondo.owl`
(both as HL7 Terminology endorses them); dm+d identifiers are SNOMED CT UK Drug Extension identifiers, so dm+d codings
use `http://snomed.info/sct`; ChEBI uses `http://purl.obolibrary.org/obo/chebi.owl` (to confirm, section 10).

The resources are packaged as a FHIR NPM package (`package.tgz`, named `medtrajectory.dictionary`) inside the open
release, and can also be downloaded on its own from the *Releases* tab. Any FHIR
terminology server (for example Ontoserver or Snowstorm) can then load the package and answer `$lookup`, `$expand` and
`$translate` ("what is `weight_gain` in HPO?") without MedTrajectory-specific code. Mappings to licensed standards
(Appendix A) follow the same local-only rule as in SSSOM: their ConceptMaps are generated inside a deployment and never
included in the open package.

### 7.2 Exporting results as FHIR

An optional export returns the same derived data as the CSV exports, as FHIR R4 resources:

| MedTrajectory output | FHIR R4 resource | Notes |
|---|---|---|
| Patient (pseudonymised ID only) | `Patient` | identifier only |
| Exposure episode | `MedicationStatement` | MedTrajectory medication code, plus each exactly mapped code (dm+d, ChEBI) as an equivalent coding; `effectivePeriod` from the episode (no end while ongoing); status: ongoing → active, stopped or switched → stopped, lapsed → completed; doses as dosage text |
| Side effect while on a drug | `AdverseEvent` | `event` coded with the side-effect concept (plus HPO/Mondo codes where mapped); `suspectEntity` = the episode's `MedicationStatement` |
| What followed a stop | `AdverseEvent` or `Observation` | proposed per `after_stop` value below; **for clinician-researcher review** |
| Treatment response | `Observation` | value coded from the `response` value set |
| Stop reason | `MedicationStatement.statusReason` | coded from the `stop_reason` value set |
| Source of each finding | `Provenance` → `DocumentReference` | one `Provenance` per resource, naming the notes (and prescribing records, by ID) it came from, with MedTrajectory as the agent (`Device`). A note is a `DocumentReference` with its source ID, date and type only, never its text or any matched text |

Handling of `after_stop` values (agreed 15 December 2026):

| `after_stop` value | Proposed resource | Proposed coding |
|---|---|---|
| `SIDE_EFFECT_RESOLVED` | the side effect's `AdverseEvent` (created if the side effect was recorded only as resolving) | a positive dechallenge, expressed with existing R4 elements (below) |
| `SIDE_EFFECT_PERSISTED` | the side effect's `AdverseEvent` (created if the side effect was recorded only as persisting) | a negative dechallenge: `outcome` = `ongoing` (below) |
| `DISCONTINUATION_SYMPTOMS` | new `AdverseEvent` | suspect entity = the stopped drug; event = the named effect, or `after_stop:discontinuation_symptoms` |
| `NEW_EFFECT` | `Observation` | linked to the stopped episode (`partOf` → its `MedicationStatement`), but not an `AdverseEvent` with the drug as suspect, because it began after the stop; the effect is named in a note on the Observation |
| `RELAPSE`, `IMPROVEMENT` | `Observation` | linked to the stopped episode (`partOf` → its `MedicationStatement`) |

R4 has no dechallenge element, so a dechallenge is expressed by combining existing ones, much as E2B
reporting combines the action taken with the drug and the reaction outcome:

| What is said | Where it goes |
|---|---|
| the reaction went away (positive) | `AdverseEvent.outcome` = `resolved` |
| the reaction continued (negative) | `AdverseEvent.outcome` = `ongoing` |
| the drug suspected | `AdverseEvent.suspectEntity.instance` → the episode's `MedicationStatement` |
| the drug was stopped | that `MedicationStatement.status` = `stopped`, with `effectivePeriod.end` = the stop date |
| it was stopped because of this reaction | `MedicationStatement.statusReason` coded `stop_reason:adverse_effect`; the link to this reaction is the `AdverseEvent`'s suspect entity (R4's `reasonReference` means why a drug was taken, so it is not used) |
| where this came from | `Provenance` → the note's `DocumentReference`, as for every finding |

No extension is needed. If analysts later want the dechallenge as one explicit field (positive, negative or unknown),
a simple coded extension can be added to MedTrajectory's profile, using the `after_stop` value set; it would be defined
in MedTrajectory's FHIR package and needs no change to the FHIR standard.

Format and access:
- `GET /api/projects/{id}/export/fhir/patient/{patientId}` returns a `Bundle` (type `collection`; also the *FHIR
  bundle* button on a patient's trajectory); `GET /api/projects/{id}/export/fhir.ndjson` returns one resource per line
  for the project, in the FHIR Bulk Data style (*Data & pipeline* page).
- The same permissions (analyst and above), audit entries and project scope apply as for the patient-level CSV
  exports. Cohort aggregates are not exported as FHIR, so small-number suppression applies only where it does today.
- Every export starts with an `export-manifest` `Provenance` naming the project, the dictionary release and each mapped
  terminology's release. Without a dictionary release, the export carries MedTrajectory codes only.
- Library: HAPI FHIR structures (Apache 2.0, compatible with GPL-3.0) in `api-service`; nothing is added to extraction.

### 7.3 Importing over FHIR (later)

A future importer could read `DocumentReference` (notes) and `MedicationRequest` or `MedicationDispense`
(prescribing) from a FHIR-enabled record, alongside today's CSV and database imports. It is not needed for the current
deployments and is not part of the milestones below.

## 8. Adding it safely

Each phase is additive and can be switched off without data loss. The schema stays on Hibernate's automatic update
(`ddl-auto: update`): every change here only adds tables and columns, which is what automatic update does safely. The
one new column on an existing table with rows, `app_user.mapping_reviewer`, has a database default so it can be added
to a populated table. Flyway (versioned migrations) is deferred to the first change that is not additive: a rename, a
dropped column, a type change or a data migration.

| Phase | Change | Guardrails |
|---|---|---|
| 1. Concepts | `concept` table seeded at start-up from the lexicon, the enums and the medication list. Read-only *Concepts* tab. | No change to extraction, storage or exports. `ConceptIdsTest` compares every generated ID with a committed list (`concept-ids.txt`): a renamed or removed label or enum value fails the build, and a new one must be added deliberately. |
| 2. Mappings | `code_system`, `terminology_code`, `concept_mapping`; packs for HPO, Mondo and ChEBI (OBO), dm+d (VTM XML) or any terminology (TSV); proposals by label matching; review. Flag `medtraj.dictionary.mappings.enabled` (`DICTIONARY_MAPPINGS_ENABLED`). | Mappings are stored only; nothing outside the dictionary reads them until a release. Packs import into new tables only. Only mapping reviewers can approve or reject. |
| 3. Mapped export | `map=` parameter and manifest. | Without `map=`, an export runs the unchanged code. With it, the mapped columns are appended to the CSV that code wrote; `MappedCsvTest` checks that every existing column is copied unchanged, including quotes, commas and line breaks. |
| 4. Open release | Releases and the open-release download: `concepts.tsv`, SSSOM sets, attribution, licence. | Releases hold only approved mappings, and an open release only systems marked open (`MappedCsvTest`, `FhirTerminologyTest`). CI runs `tools/check-no-licensed-terminology.sh`, which fails if licensed distribution files (SNOMED CT RF2, MedDRA ASCII, ICD, LOINC) are committed. |
| 5. FHIR terminology | `CodeSystem`, `ValueSet` and `ConceptMap` resources and the FHIR package, in each open release. | Built from the same snapshot as SSSOM; tests validate every resource against the core R4 specification (HAPI FHIR validator, offline) and check that every SSSOM row is a ConceptMap target and vice versa. |
| 6. FHIR export | `/export/fhir/...` endpoints behind flag `medtraj.export.fhir.enabled` (`FHIR_EXPORT_ENABLED`). | Read-only over the same derived data as the CSV exports. Tests build a synthetic patient's export, validate it against core R4, and check that no note text appears in it. Validation against the UK Core profiles is not yet automated (section 10). |

Across all phases:
- `ShowcasePatientTest`, `SampleDataCopiesTest` and the full suite pass unchanged, since none of this alters
  extraction or trajectories.
- No concept ID or stored label is renamed; deprecation with `replaced_by` is the only way to retire one.
- Turning a flag off hides the feature and leaves its tables untouched.

Configuration (`.env` or the stack file):

| Setting | Default | Purpose |
|---|---|---|
| `DICTIONARY_MAPPINGS_ENABLED` | `false` | packs, mapping review, releases, mapped exports |
| `FHIR_EXPORT_ENABLED` | `false` | FHIR R4 export of trajectories |
| `FHIR_CANONICAL_BASE` | `https://example.org/medtrajectory` | canonical base of MedTrajectory's FHIR resources; replace before a public release |

## 9. Roles

- **Dictionary editor** (admin): loads packs, proposes and adds mappings, cuts releases and records their DOI.
- **Mapping reviewer** (clinician-researcher): approves or rejects mappings, and can add one by hand. An administrator
  makes a user a reviewer on the *Users* page.
- Both actions are written to the audit log with the user and the before and after values.

## 10. Open questions

- Side effects and outcomes managed in Postgres like medications, with system concepts and admin-editable
  phrases: design agreed in [EDITABLE-CONCEPTS.md](EDITABLE-CONCEPTS.md), not yet built.

- Confirm the licences of ChEBI and OAE before their first release.
- Whether CRIS structured prescribing is coded with dm+d; if so, dm+d mappings also make the join with structured
  records direct.
- How ATC codes are shown in an open release: as references only, with attribution.
- FHIR (section 7): the permanent canonical base URL; whether a FHIR Implementation Guide is worth publishing or the
  package alone is enough; confirming ChEBI's FHIR system URI against HL7 Terminology.
- Validating the FHIR export against the UK Core R4 profiles in CI: it needs the UK Core package from the FHIR package
  registry, which the build environment could not reach.
- Whether a lapsed episode (no documented stop) is best `completed` or `unknown` in `MedicationStatement.status`.

---

## Appendix A: Licensed packs

For sites holding a licence, the same pack mechanism loads licensed terminologies. They are optional, local to a
deployment and never needed by an open release.

| Standard | Licence summary | Pack input |
|---|---|---|
| SNOMED CT UK Edition and Drug Extension | free in the UK via TRUD under the affiliate licence; distributing products that include SNOMED CT requires being a SNOMED International Affiliate | RF2 release files from TRUD |
| MedDRA | subscription; non-commercial academic access is available, but content may not be published or shared | MedDRA ASCII distribution |
| ICD-10 | WHO licence needed to incorporate it in software | WHO or NHS classification files |
| ICD-11 | CC BY-ND 3.0 IGO, no adaptation; mappings to ICD-11 need a separate written agreement with WHO | ICD-11 API or release files |
| LOINC | free to use and redistribute with attribution; no changes and no derived vocabulary standard; some content carries third-party copyright | LOINC CSV distribution |

How licensed packs differ from open ones:

1. **Licence registry.** An admin registers each licence (standard, licensee organisation, release, expiry, reference).
   A licensed pack can be loaded and enabled for a project only under a registered licence. MedTrajectory records the
   declaration and who made it; compliance stays with the organisation.
2. **Local mappings only.** Mappings to a licensed standard are stored and exported within the deployment. They are
   excluded from open releases and from SSSOM publication unless the licence explicitly allows it.
3. **Audit.** Loading a pack, approving a mapping to it and every mapped export to it are written to the audit log.
4. **Expiry.** When a registered licence expires, its pack is disabled for new exports; past exports and their
   manifests are unaffected.

## Appendix B: Effort and milestones

| Milestone | Contents | Status |
|---|---|---|
| 1. Open foundation | Phases 1–2: concepts, packs, proposals, review | done (December 2026) |
| 2. Open release | Phases 3–4: mapped export, manifest, releases, open-release download | done; first published release with a DOI still to come |
| 3. FHIR | Phase 5: terminology resources and package; phase 6: R4 export with validation | done (core R4); UK Core validation to add |
| 4. More open packs | Mondo and ChEBI load with the same OBO importer | ready; loading and reviewing is curation work |
| 5. Licensed packs | licence registry, then SNOMED CT (about 2 weeks), MedDRA, ICD-10/11, LOINC (about 1 week each) | not started |

Clinician-researcher review time: a few days for the 54 medications, 30 side effects and the outcome value sets.
