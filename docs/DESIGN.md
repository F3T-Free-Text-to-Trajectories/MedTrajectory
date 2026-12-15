# Design notes

## How the prototype meets the system requirements

| Requirement | Implementation |
|---|---|
| Dockerised microservices | `docker-compose.yml`: `frontend`, `api-service`, `extraction-service`, plus OpenSearch, Kafka and Postgres (and optional Ollama, Dashboards, Kafka UI). Multi-stage images (`docker/java-service.Dockerfile`, `frontend/Dockerfile`). |
| Modern Java (Spring Boot, Hibernate, Lombok) | Spring Boot 3.5 / Java 21; JPA entities with Hibernate (`api-service/.../user`, `project`, `ontology`, `ingest`, `audit`); Lombok throughout. |
| Modern HTML5/JS, responsive UI (Node.js) | React 18 + Vite built with Node; responsive CSS grid layouts; SVG timeline using ResizeObserver; mobile breakpoints. |
| User and project management; access only to authorised projects | `ProjectAccessService` enforces membership and role (Viewer / Analyst / Owner) on every project endpoint. Admins manage users and projects. Non-members get 404. Everything is audited. |
| OpenSearch as primary data store | Notes, mentions and medication records live in OpenSearch (`medtraj-common/.../search`, mappings in `resources/opensearch`). Postgres holds only accounts and configuration. |
| Upload of notes (patient ID, date, note type, text) and medication records (patient_id, drug, date) | `IngestWorker` reads any `RowSource`: CSV uploads (`CsvRowSource`) or a SELECT on a registered database (`JdbcRowSource`, `datasource/`), with header aliases, validation and line-numbered rejection reports. Rows carry the source system's ID (stored as `<project>:<id>`); each import either replaces the project's data of that kind (old rows removed only after the new ones are stored) or appends, overwriting by ID. |
| Kafka to track and manage the pipeline | `medtraj.documents.ingested` drives the extraction workers; `medtraj.pipeline.events` reports per-note outcomes; the API tracks job progress from these events. |
| Manage a medication ontology and select project scope | `/ontology` admin UI and API (54 seeded concepts with ATC codes and synonyms); per-project scope selection with versioning, so workers refresh cached scopes. |
| Identify medication, treatment response and side effects for in-scope medications | `RuleBasedMedicationExtractor` (core) and `MedSpacyMedicationExtractor` (with the `medspacy-service`), `LlmMedicationExtractor` and `HybridMedicationExtractor` (extraction-service). |
| Derive patterns such as polypharmacy and treatment failure | `TrajectoryBuilder`: episodes, antipsychotic and psychotropic polypharmacy, treatment failure (inefficacy, intolerance, mixed), switch patterns, treatment-resistance criteria and clozapine delay. `CohortAnalyzer`: suppressed cohort summaries. |
| Visualise medication trajectories on a responsive timeline | `frontend/src/components/Timeline.jsx` (per patient, linked to highlighted source notes) `Landscape3D.jsx` (rotatable 3D ribbons, SVG with its own projection) and `CohortCharts.jsx` (cohort: calendar, aligned, sequence Sankey, stacked patient rows), computed by `CohortTimelines` in core. |

## How it maps to the grant proposal

* **Structured, research-ready representations.** Episode, pattern, polypharmacy, patient and mention CSV exports.
* **Cohort-level longitudinal summaries.** Cohort overview with switch sequences, trials per patient and treatment-resistance/clozapine metrics; cohort trajectories over calendar time, aligned to first antipsychotic, as treatment sequences, and as stacked individual timelines.
* **Working directly with research databases.** Read-only SQL imports from SQL Server, PostgreSQL, MySQL/MariaDB and Oracle, administered per project, with every query audited.
* **Open-weight LLMs and avoiding vendor lock-in.** Any OpenAI-compatible endpoint can be used; Ollama is bundled; the model is a configuration setting.
* **Transparency and communicating uncertainty.**
  * Every extracted item links to its evidence sentence and offsets.
  * Each mention carries a confidence score and the name of the extractor that produced it.
  * Hypothetical, historical and negated mentions are kept but excluded from exposure.
  * Analytic assumptions are shown next to the results.
* **Not for individual clinical decision-making.** A persistent banner, population-level defaults (viewers see suppressed aggregates only), and audited patient-level access.
* **Privacy-preserving example datasets and schemas.** `tools/generate_synthetic_data.py` and `sample-data/`, with the schemas documented in the README.
* **Lived-experience input on language and framing.** The lexicons, labels and assumption text are kept in a small number of readable files (`ClinicalLexicons.java`, `frontend/src/format.js`) so they can be reviewed and changed with advisors.

## Test status
* `mvn verify`: all modules build and 59 unit tests pass.
* An end-to-end run against live OpenSearch and Kafka exercised every API area and the UI. See the README for the full list.
* Database import was tested end to end against an H2 database standing in for a research database: connection admin and test, preview with column mapping, rejection of writes and unsafe URL options, notes and medication imports through extraction, append and replace modes (repeat imports overwrite by ID; replace removes only that kind; an import with no valid rows keeps existing data; concurrent imports are refused), and 403s for viewers. The SQL Server, PostgreSQL and MariaDB drivers are bundled but were not run against live servers here. The Oracle driver is not bundled (its licence is not GPL-compatible) and can be added to the API image's `/app/drivers`.

## Validation status (synthetic data)
Running the rule-based engine over the bundled synthetic cohort as it then was (80 patients, 1,978 notes, 2,383 records; measured before 72 correspondence notes copying older text and 12 medication reviews with dated history lines were added, and before the prescribing records were thinned to 1,140):

* It identifies **10 of 10 clozapine initiations**, with no false starts from mentions such as
  "clozapine was offered; he declined clozapine".
* It finds 18 patients meeting treatment-resistance criteria, 62 inadequate-response failures,
  21 intolerance failures and 9 patients with sustained antipsychotic polypharmacy.

These figures demonstrate that the pipeline works end to end. **They are not accuracy estimates.**
Accuracy must be measured against clinician-annotated notes, which is planned in the evaluation.

## Suggested next steps
1. Build an annotation set from real clinical notes, then measure precision and recall for each attribute and for each mode (rules, medSpaCy, LLM, hybrid).
2. Add dose-equivalence (e.g. chlorpromazine or DDD equivalents) to the ontology, so dose trajectories can be compared across drugs.
3. Precompute trajectories in the pipeline (a Kafka Streams or batch job) so very large cohorts can be analysed.
4. Add Flyway migrations, OpenSearch and Kafka TLS, and SSO (for example the institution's identity provider via OIDC) for deployment.
5. Concept dictionary: done for open standards (dm+d, ChEBI, HPO, Mondo; ATC by reference), with mapped exports, open
   releases and FHIR R4 (see [CONCEPT-DICTIONARY.md](CONCEPT-DICTIONARY.md)). Still to do: the first published release
   with a DOI, UK Core validation of the FHIR export, and licensed packs (SNOMED CT, MedDRA, ICD, LOINC).
