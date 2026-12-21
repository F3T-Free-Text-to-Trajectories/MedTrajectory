# MedTrajectory

**From Free Text to Trajectories: a data tool for analysing medication patterns in psychosis care.**

Prototype built for the Wellcome Mental Health Data Prize.
MedTrajectory takes structured prescribing records and unstructured clinical notes, extracts the
in-scope medications from the notes, and turns both into research-ready medication trajectories.
For each medication it records dose, treatment response, side effects and adherence. From the
trajectories it derives polypharmacy, treatment failure, treatment-resistance criteria and clozapine timing.
It is a research and service-analysis tool for population-level questions. **It is not for individual clinical decision-making.**

### Conceptual architecture

![Conceptual architecture](docs/conceptual-architecture.svg)

MedTrajectory is built in six layers. The **presentation** layer is the web user interface: analysis views, data and
administration. The **application** layer is the REST API and the extraction workers, coordinated through a message
queue. The **service** layer holds the clinical services, all built on the medication ontology and each project's
scope (medication extraction, response and side effects, medication trajectories, treatment patterns), and the generic
services beneath them (access, ingestion, copy detection, audit, export). The **data access** layer holds the
repositories and clients for the search, relational and event stores, which form the **data** layer. **Infrastructure**
is service orchestration: scheduling, secrets and networking.

### Deployment

![Deployment architecture](docs/architecture.svg)

MedTrajectory runs as containers in three tiers. The web tier serves the UI; the application tier holds the API,
the extraction workers and the medSpaCy service (both scale out); the data tier holds the stores and
their persistent volumes. The model server and the source databases sit outside the platform. The repository
includes a Docker Compose set-up for a single machine and a Docker Swarm stack for a cluster
(see [docs/DEPLOY-SWARM.md](docs/DEPLOY-SWARM.md)); the same images can run on another orchestrator.

| Component | Technology | Role |
|---|---|---|
| `frontend` | React 18 + Vite, served by nginx | Responsive UI: cohort dashboard, patient timelines, documents, uploads, scope, ontology, users |
| `api-service` | Spring Boot 3.5, Spring Security (JWT), Hibernate/JPA, Lombok | Users, projects and per-project access control, ontology, CSV upload, job tracking, analytics, exports, audit |
| `extraction-service` | Spring Boot 3.5, Spring Kafka | Kafka worker that extracts medication information from notes (rules, medSpaCy, open LLM, or hybrid) |
| `medspacy-service` | Python, FastAPI, medSpaCy | Medication certainty, side effects and response for medSpaCy extraction, the default (2 replicas; `MEDSPACY_REPLICAS=0` turns it off) |
| `medtraj-core` | Plain Java 21, no dependencies | Extraction engine and trajectory analytics (episodes, polypharmacy, treatment failure, cohort summaries) |
| `medtraj-common` | Spring | OpenSearch document store, index mappings, pipeline events |
| OpenSearch 2.19 | | **Primary store** for notes, extracted mentions and structured medication records |
| Kafka 3.9 (KRaft) | | Data pipeline: `medtraj.documents.ingested` → workers → `medtraj.pipeline.events` |
| PostgreSQL 16 | | Users, projects, memberships, ontology, jobs, audit log (via Hibernate) |
| Ollama (optional) | | Serves an open-weight LLM inside the secure environment |

## Quick start

Requires Docker with Compose v2 and about 4 GB of free memory, plus up to 1 GB for each medSpaCy replica (2 by default).

```bash
cp .env.example .env          # change the secrets
docker compose up --build     # first build takes a few minutes
open http://localhost:8088
```

Sign in as `admin` with the `MEDTRAJ_ADMIN_PASSWORD` from `.env`. With `MEDTRAJ_DEMO_ENABLED=true`, the first start
creates the project **"Demo: synthetic psychosis cohort"** and loads the synthetic dataset in `sample-data/`
(80 simulated patients, about 2,100 notes and 1,200 prescription records), with a small-number suppression
threshold of 2. It also creates two demo accounts,
`analyst` and `viewer`, with password `MEDTRAJ_DEMO_USER_PASSWORD`, so you can see how each role is restricted.
Extraction of the demo notes takes about 2 minutes; progress is shown on *Data & pipeline*.

To deploy on a **Docker Swarm** using the images CI publishes to Docker Hub, see
[docs/DEPLOY-SWARM.md](docs/DEPLOY-SWARM.md) (`docker-stack.yml`, `deploy/swarm-deploy.sh`).

Optional profiles:

```bash
docker compose --profile tools up -d   # OpenSearch Dashboards :5601, Kafka UI :8090
docker compose --profile llm up -d     # Ollama, for LLM or hybrid extraction (see below)
```

## What it does

### Users, projects and access control
* Administrators create user accounts and projects. People can also **request an account** from the sign-in page, giving their email address and a note to the administrator; an administrator approves or declines each request on the *Users* page (the menu shows how many are waiting), and approval creates the account with the password the requester chose. Set `MEDTRAJ_SELF_REGISTRATION=false` to hide it. Administrators can correct a user's display name or email (*Edit* on
the *Users* page; each email belongs to one account, and the change is audited); the username cannot change. Users see
**only the projects they are members of**.
  Requests for any other project return 404, so a project's existence is not revealed.
* Project roles:
  * **Viewer**: small-number-suppressed cohort analytics only.
  * **Analyst**: adds pseudonymised patient timelines, documents, uploads and CSV exports.
  * **Owner**: adds members, medication scope and analytic settings.
* Every OpenSearch document carries its `projectId`, and every query is filtered by it.
* Logins, uploads, patient-level views, exports and configuration changes are written to an audit log.

### Data upload
CSV files with flexible header names and UTF-8 or BOM encoding. Dates may be `yyyy-mm-dd`, `dd/mm/yyyy`, ISO timestamps or `04 Mar 2021`.

An upload may be at most 500 MB. A larger CSV can be uploaded compressed, as a `.csv.gz` or as a `.zip` holding one CSV: it is unpacked on arrival (up to `MAX_UNPACKED_UPLOAD_MB`, 8 GB by default). CSV text usually compresses 5–8 times.

| File | Required columns | Optional |
|---|---|---|
| Clinical notes | `note_id`, `patient_id`, `date`, `text` | `note_type` |
| Medication records | `record_id`, `patient_id`, `medication` (or `drug`), `date` | `dose` |

`note_id` and `record_id` are the identifiers from the source system (for example a document ID). They may contain
letters, digits and `. _ - : @ ~ +` (at most 200 characters). IDs are scoped to the project, so two projects can hold
the same source note.

**Replace or append.** Every upload or import chooses what happens to the project's existing data *of the same kind*
(importing notes never touches medication records, and vice versa):

* **Replace** (default): the import becomes the project's complete set. After the new rows are stored, notes or
  records that were not in the import are deleted, notes together with their extracted mentions. If the import fails
  or has no valid rows, the existing data is kept. The UI asks for confirmation when data would be replaced.
* **Append**: rows are added; a row whose ID already exists overwrites that note or record (and the note is
  re-extracted).

Only one import of each kind can run in a project at a time; a notes import also waits for a running
*Re-run extraction*.

Invalid rows are rejected and reported back with their row numbers. Medication strings such as
`OLANZAPINE 10MG TABLETS` or `Risperdal Consta 37.5mg` are normalised to the ontology, and unmapped
records are counted.

### Import directly from a database (SQL Server, PostgreSQL, MySQL/MariaDB, Oracle)
As well as uploading CSV files, analysts can pull notes or medication records straight from a research database.

1. **An administrator registers the connection** under *Admin → Databases*: name, JDBC URL, a **read-only**
   database account, and the projects that may use it. Passwords are encrypted at rest (AES-256-GCM, key from
   `MEDTRAJ_DATASOURCE_KEY`) and never shown again. *Test* checks the connection.
2. **An analyst writes a SELECT** on the project's *Data & pipeline* page, aliasing columns to the names above,
   for example:
   ```sql
   SELECT doc_id AS note_id, patient_id, doc_date AS date, doc_type AS note_type, doc_text AS text
   FROM   clinical_documents
   WHERE  doc_date >= '2015-01-01'
   ```
3. **Preview** shows the first 20 rows and how each column maps; missing required columns block the import.
   **Import all rows** streams the full result through the same pipeline as a CSV upload (Kafka, extraction,
   job progress).

Safeguards: only a single `SELECT`/`WITH … SELECT` statement is accepted (no writes, `INTO`, `EXEC`,
`OPENROWSET`, multiple statements); connections are opened read-only with a query timeout (default 30 minutes);
risky driver options (`INIT=`, `allowLoadLocalInfile`, `socketFactory`, …) are rejected; every preview and import
is audited with the SQL text. Connections are offered only to the projects an administrator grants.

The query must return a `note_id` / `record_id` column (see above). To refresh a project from the database, re-run the
query with **Replace**; to add a new period, run a query for that period with **Append**. The preview warns about IDs
that would be rejected or that repeat within the previewed rows.

The JDBC drivers for SQL Server, PostgreSQL and MariaDB/MySQL are bundled. **Oracle's driver is not**: its licence
(Oracle Free Use Terms) is not compatible with MedTrajectory's GPL-3.0 licence. To import from Oracle, add the driver
to your own copy of the API image. The image loads any driver jar placed in `/app/drivers`:

```dockerfile
# Dockerfile, next to ojdbc11.jar downloaded from Oracle (accepting Oracle's terms)
FROM your-dockerhub-namespace/medtraj-api-service:latest
COPY ojdbc11.jar /app/drivers/
```

Build and push it, set `API_IMAGE` in `deploy/stack.env` to that image, and redeploy. Without the driver, an Oracle
connection test says the driver is missing. Other JDBC-only sources can be added the same way.

### Pipeline (Kafka)
1. **Upload.** Notes are indexed in OpenSearch as `PENDING` and one event per note is published to
   `medtraj.documents.ingested`. Events are keyed by patient so that each patient's notes stay in order.
2. **Extract.** Each `extraction-service` instance consumes these events. It fetches the project's
   in-scope medications (cached by scope version), extracts mentions, stores them in the `medtraj-mentions`
   index, and reports success or failure on `medtraj.pipeline.events`.
3. **Track.** The API consumes the pipeline events and updates the job's progress, which the UI polls.
   Scale out with `EXTRACTION_REPLICAS`. Owners can **re-run extraction** after changing the scope.

Each note carries the id of the job that last queued it, and the extraction service only works on a note that is
still `PENDING` and belongs to the message's job. Duplicate deliveries, and messages left over from an earlier
import of the same notes, are therefore skipped. A job completes only when its counters cover every record and
none of its notes is still waiting; a sweep every 30 s re-checks jobs at that point.

**Pause, resume and cancel** (analysts, from the job table):
- **Pause** stops reading the file after the current batch and marks the job's waiting notes `PAUSED`. The
  extraction service skips them as it reaches them. **Resume** carries on reading and puts the paused notes back in
  the queue.
- **Cancel** stops reading and marks the job's notes not yet extracted as `CANCELLED`. They show as not extracted
  until you re-run extraction. Notes already extracted keep their results. A cancelled `REPLACE` import keeps the
  existing notes, because the old notes are only removed at the end of a complete import.
- A paused job still blocks new imports into the project; cancel it first.

### Medication ontology and project scope
The bundled ontology covers 54 UK psychotropics and related medicines across six classes:
antipsychotics, antidepressants, mood stabilisers, anxiolytics/hypnotics, anticholinergics and others.
Each entry has its ATC code and brand and alternative names (e.g. *Zyprexa*, *Xeplion*, *Clopixol*, *Priadel*).
Administrators can edit it in the UI. Each project selects its **analysis scope** from it, and only
in-scope medications are extracted and analysed.

### Concept dictionary and FHIR
Every medication, side effect and outcome value has a stable concept ID (`olanzapine`, `weight_gain`,
`after_stop:side_effect_resolved`), listed on the *Concepts* tab of the medication ontology page. Two optional
features build on it, both off by default and described in [docs/CONCEPT-DICTIONARY.md](docs/CONCEPT-DICTIONARY.md):

* **Mappings** (`DICTIONARY_MAPPINGS_ENABLED=true`): an administrator loads each open terminology from the site's own
  download (HPO, Mondo or ChEBI `.obo`, the dm+d VTM `.xml`, or a TSV), MedTrajectory proposes mappings by matching
  labels, and mapping reviewers (clinician-researchers, set on the *Users* page) approve or reject them. A release
  freezes the approved mappings; it can be downloaded as an open release (`concepts.tsv`, SSSOM mapping sets, a FHIR
  package, attribution) for deposit with a DOI. A project that chooses a release can add mapped codes to its exports.
* **FHIR export** (`FHIR_EXPORT_ENABLED=true`): a patient's trajectory as a FHIR R4 Bundle, or the whole project as
  NDJSON: episodes as `MedicationStatement`, side effects as `AdverseEvent`, responses and findings after a stop as
  `Observation`, each with a `Provenance` naming the notes it came from. Notes appear by ID, date and type only, never
  their text.

Set `FHIR_CANONICAL_BASE` to a permanent URL the project controls before publishing a release.

### Extraction: what is identified in each note
For each in-scope medication mention:

* **Dose, frequency and route.**
* **Action:** start, stop, increase, decrease, continue, or switch from/to.
* **Certainty:** current, historical, hypothetical/planned, or negated/declined.
  Only *current* mentions create exposure.
* **Treatment response:** good, partial, none, or worsening/relapse.
* **Adherence.**
* **Discontinuation reason:** adverse effect, inefficacy, non-adherence, or patient choice.
* **Side effects:** about 30 canonical effects, with negation detection, and effects the note explicitly labels as
  side effects but the vocabulary lacks, recorded as "Other: …".
* **What followed a stop:** a side effect resolving, relapse, improvement, withdrawal symptoms or a new effect.

Every result keeps character offsets and the evidence sentence, so it can be checked against the source note in the UI.

The mode is configurable. `EXTRACTION_MODE` sets the deployment default, which is `MEDSPACY` if it is not set, and
each project can choose its own (see *Project-level extraction settings*). Every mode needs the rules; `MEDSPACY`,
or a medSpaCy hybrid base, also needs the medSpaCy service, and `LLM` and `HYBRID` need a model server.

| `EXTRACTION_MODE` | How it works |
|---|---|
| `RULES` | A transparent, deterministic extractor. The lexicons are in `ClinicalLexicons.java`, so clinicians and lived-experience advisors can review exactly what is matched. Side effects and responses are copied at start-up into the deployment's vocabulary in Postgres, which every extraction type matches and administrators extend on *Ontology → Side effects* and *Responses* (new side effects, more phrases, built-in patterns switched off); each note records the vocabulary version it was read with (docs/EDITABLE-CONCEPTS.md). It handles coordinated lists, switch "from/to" phrasing, causal "due to …" links and NegEx-style negation. A side effect reported in a sentence that names no drug goes to the drug of the sentence before, unless it is denied. |
| `LLM` | An open-weight model through any OpenAI-compatible endpoint (Ollama, vLLM, llama.cpp). Only the parts of a note that name an in-scope drug are sent, in chunks of up to 6,000 characters (`LLM_MAX_CHARS`). The model returns strict JSON, and each item is grounded back in the note: the drug is normalised to the project scope, and the evidence and offsets are located in the text. Items that cannot be grounded are dropped, and a drug the model does not report is not recorded. A side effect outside the vocabulary is recorded as "Other: …". Every mention gets a confidence of 0.85. If the model call fails, the whole note is read by the rules (`(llm-fallback)`). |
| `HYBRID` | A base extractor and the LLM both read the note. The base is the rules or medSpaCy (as in `MEDSPACY`), set for the deployment with `EXTRACTION_HYBRID_BASE` (`RULES` if not set) or per project with the *Hybrid base* setting. For a mention both find (the same drug in the same sentence), the base's spans are kept, and so are its dose, frequency and route; the LLM's are used only where the base found none. The LLM's reading is taken for certainty (when it is not current), action (when it is more than a plain mention), response, adherence and stop reason, and the side effects of both are combined. A mention only the base finds keeps the base's reading; one only the LLM finds is added. If the LLM call fails, the note keeps the base's result (`(llm-fallback)`); if the medSpaCy base fails, the rules are used (`(medspacy-fallback)`). |
| `MEDSPACY` | [medSpaCy](https://github.com/medspacy/medspacy) (the `medspacy-service`) and the rules both read the note. medSpaCy decides each mention's certainty (ConText: negated, historical, hypothetical; Sectionizer: past-medication, family-history and allergy sections; PyRuSH sentences), and drops mentions about someone else. For a mention both find, the rules supply dose, frequency, route, action, adherence and stop reason. A mention only medSpaCy finds is recorded as a plain mention with medSpaCy's certainty; one only the rules find (e.g. a very short synonym medSpaCy's tokeniser misses) keeps the rules' reading. Side effects and treatment response come from medSpaCy's findings instead of the rules: each goes to the nearest drug in its sentence or, if its sentence names none, to the single drug of the sentence before (not when it is denied); someone else's, uncertain and conditional findings are left out. No GPU or model is needed. If the service cannot be reached, the note is read by the rules (`(medspacy-fallback)`). |

Whichever the mode, MedTrajectory then applies the same steps to every note's mentions: typographic apostrophes are
read as plain ones, drugs in dated medication histories and allergy entries are labelled historical, a request to
stop a drug leaves it current, and what followed a stop is recorded apart (see the sections below). The
*Data & pipeline* page shows which extractor read each note (see *Extraction status*).

To use the LLM modes with the bundled Ollama:

```bash
docker compose --profile llm up -d ollama
docker compose exec ollama ollama pull llama3.1:8b
# in .env: EXTRACTION_MODE=HYBRID, then
docker compose up -d extraction-service
```

#### Using a vLLM server (e.g. MedGemma)

The extractor calls any OpenAI-compatible `/v1/chat/completions` endpoint with temperature 0 and JSON output. A vLLM server elsewhere in the environment works as it is:

1. **Make vLLM reachable from the MedTrajectory nodes.**
   - Start it listening on all interfaces, not only localhost: `vllm serve … --host 0.0.0.0 --port 8000`.
   - Allow port 8000 from the Swarm nodes.
   - Check from a MedTrajectory node with `curl http://<vllm-host>:8000/v1/models`. Note the model `id` it lists.
2. **Configure MedTrajectory** in `deploy/stack.env` (Swarm) or `.env` (Compose):
   ```bash
   EXTRACTION_MODE=HYBRID                     # or LLM
   LLM_BASE_URL=http://<vllm-host>:8000/v1    # the VM's internal name or IP; not localhost (that is the container)
   LLM_MODEL=google/medgemma-27b-text-it      # exactly the id from /v1/models (may be a local path)
   LLM_TIMEOUT=300s                           # a 27B model on long notes can exceed the 120s default
   LLM_API_KEY=                               # only if vLLM was started with --api-key
   ```
   Then redeploy with `./deploy/swarm-deploy.sh`, or `docker compose up -d extraction-service`.
3. **Size the load.** `LLM_PARALLEL_REQUESTS` (default 6) is how many requests the server receives at once, all extraction replicas together; vLLM batches them, so raise it if the GPU has headroom (e.g. `LLM_PARALLEL_REQUESTS=30` on an A100). Each replica takes an equal share and extracts that many notes at once; the API gives the notes queue at least that many partitions when it starts, so set the value for both services (the stack files pass it to both) and restart the API first. Only the LLM's load rises: medSpaCy calls stay at `EXTRACTION_CONCURRENCY` per replica, and `EXTRACTION_REPLICAS` must match the number of extraction replicas actually running. Lowering it later leaves the extra partitions in place, which is harmless.
4. **Check it is being used.** Each note's page shows "extracted by …".
   - `llm:google/medgemma-27b-text-it`, or `hybrid(…+llm:…)`, means the model was used.
   - A label ending in `(llm-fallback)` means the model call failed and rules were used for that note. Look at the extraction-service logs; the usual causes are a timeout or an unreachable host.
   - Re-run extraction on the *Data & pipeline* page to apply the model to notes extracted earlier.

If the model's chat template rejects system messages (some Gemma templates do), set `LLM_SYSTEM_ROLE=false`: the instructions are then sent at the start of the user message instead. If the server rejects `response_format`, set `LLM_JSON_MODE=false`. The extractor still parses JSON from the reply.

#### Using medSpaCy

`medspacy-service/` is a small Python service. It turns the project's medication scope (names, brands, synonyms) into medSpaCy target rules, then runs ConText and the Sectionizer over each note. The scope is sent once per project and cached.

What medSpaCy decides:
* **Medications:** which mentions count, and whether each is current, historical, hypothetical, negated or someone else's.
* **Side effects:** "denies weight gain" is a documented absence; "?akathisia" and "wondered whether it caused…" are left out as uncertain; "mother had sedation" is left out.
* **Treatment response:** "has not improved" means no response; "if no response…" is conditional and left out.

Side effects and response phrases come from the same lists the rules use (`ClinicalLexicons.java`), sent to the service with each project's scope, so every mode uses the same terms. Each one is linked to a medication:
* by direction: "sedation **on** olanzapine", "response **to** lithium" point forward; otherwise the medication before it in the same clause;
* after "due to" / "because of", to the medication being stopped or switched from ("switched from quetiapine to aripiprazole due to lack of response");
* if its sentence names no medication, to the single medication of the sentence before ("Started olanzapine. Has since gained weight.").

The same applies when medSpaCy is the base of the `HYBRID` mode; the model's side effects and response are then added to these.

* **It is the default.** `EXTRACTION_MODE=MEDSPACY` unless set otherwise, and the medSpaCy service runs with 2 replicas by default (`MEDSPACY_REPLICAS`; `0` turns it off for deployments that use only the rules or an LLM). `docker compose up -d` and `./deploy/swarm-deploy.sh` start it. To use medSpaCy as the base of `HYBRID` instead, set `EXTRACTION_MODE=HYBRID` and `EXTRACTION_HYBRID_BASE=MEDSPACY`. The image `medtraj-medspacy-service` is built by the same GitHub Actions workflow.
* **Check it is being used.** Each note's page shows `medspacy+rules`. A label ending in `(medspacy-fallback)` means the service could not be reached and rules were used for that note.
* **Tune the context rules** in `medspacy-service/rules.json`: extra ConText phrases (e.g. "to be considered", "previously tried") and section headings (e.g. "Drug history:"), added to medSpaCy's defaults. Edit and rebuild, or mount your own copy and point `MEDSPACY_RULES` at it.
* **Long notes:** medSpaCy's time grows with the square of a note's length (about 20 s for 100,000 characters, over 5 minutes for 400,000), and spaCy refuses a text over 1,000,000 characters. So a note over `MEDSPACY_LONG_NOTE_CHARS` (default 120,000) is read in pieces of at most `MEDSPACY_PIECE_CHARS` (default 25,000), each ending at a blank line, a line break, a sentence end or a space, so no sentence is cut; positions are reported in the whole note, and the results are the same as reading it whole (400,000 characters: about 35 s; 2,000,000: about 3 minutes). Shorter notes are read whole, as before. A piece starts without the section heading above it, so a mention just after a split has no section. The extraction service waits `MEDSPACY_TIMEOUT` (30 s) plus `MEDSPACY_TIMEOUT_PER_100K_CHARS` (10 s) for every 100,000 characters: 40 s at 120,000 characters, 230 s at 2,000,000.

#### Project-level extraction settings

Each project can choose its own extraction type under *Settings & members → Extraction* (project owners):
- **Extraction type:** Rules, LLM only, Hybrid or medSpaCy.
- **Hybrid base:** for Hybrid, what the model's reading is combined with: Rules or medSpaCy.

Anything left blank uses the deployment defaults (`EXTRACTION_MODE`, `EXTRACTION_HYBRID_BASE`). The model and its server (`LLM_*`) are set once for the deployment, and every project with an LLM or hybrid type uses it.

Saving applies to notes extracted from then on. To apply it to notes already processed, re-run extraction on *Data & pipeline*. Each note records the extractor that produced it, e.g. `hybrid(medspacy+rules-v1+llm:google/medgemma-27b-text-it)`. medSpaCy types use the medSpaCy service, which runs by default (`MEDSPACY_REPLICAS=2`).

#### Comparing extraction set-ups (evaluation runner)

The extraction-service image includes a batch runner that sends the same notes through several configurations ("arms": mode, model endpoint, hybrid base), using exactly the extractors the service uses. Projects are not touched.

```bash
docker run --rm --user "$(id -u):$(id -g)" -v "$PWD/eval:/eval" --entrypoint java \
  <namespace>/medtraj-extraction-service:<version> \
  -cp /app/app.jar -Dloader.main=uk.ac.kcl.medtraj.extraction.eval.EvalRunner \
  org.springframework.boot.loader.launch.PropertiesLauncher /eval/arms.json [arm-name ...]
```

`/eval` holds `notes.jsonl` (`note_id`, `patient_id`, `date`, `note_type`, `text` per line), `scope.json` (concepts as in the ontology API) and `arms.json`:

```json
{"notes": "notes.jsonl", "scope": "scope.json", "out": "runs", "arms": [
  {"name": "4b-hybrid", "mode": "HYBRID", "hybrid_base": "RULES", "concurrency": 2,
   "llm": {"base_url": "http://t4-host:8000/v1", "model": "google/medgemma-1.5-4b-it", "timeout_seconds": 300, "max_chars": 6000}}]}
```

Each arm writes `runs/<arm>/mentions.jsonl` (one line per note, with its latency and extractor labels) and `runs/<arm>/summary.json` (fallbacks, latency percentiles, token use). An interrupted arm resumes where it stopped.

### Medication histories written as dated lines
A medication review or admission summary often lists past treatment as dated lines under a "Current" line:
"Oct 2016 – Aripiprazole 15mg mane and Lithium 600mg nocte", "Jan 2015 - June 2016 – …", "ADMISSION 2007 – …".
Read on their own, such lines look current, and extractors disagree on them. A line that starts with a month and
year, a year or a range of them, then a dash or colon, recounts that period; its text runs on until the next dated
line, a line about the present ("Current", "Plan", "Mental state", …) or the end of the note. After any extraction
type, a mention in such a line is labelled **historical** at the note's own date, if the period began more than
30 days before the note: it is shown (a dashed circle on the timeline) but adds no exposure, so a recollected
history never creates episodes. Negated and hypothetical labels are kept ("refused lithium" stays a refusal), and
lines with a full date (13/03/2016) are events in the note, not history. Exposure comes only from notes written at
the time and from prescribing records.

### Allergies and adverse reactions
An allergy or adverse-reaction entry ("b) Allergies and/or side effects – Drug allergies: Haloperidol – EPSE")
records a reaction to a drug the patient took before, and is carried into later notes so it is not prescribed
again. It is neither current exposure nor a plan. The section runs from its heading ("Allergies", "Drug
allergies", "Adverse drug reactions", "ADRs", "Intolerances", numbered or not) to the next blank line, numbered
line or "Heading:" line. After any extraction type, a drug in it is labelled **historical**, and the reaction is
kept as a side effect. medSpaCy's own default for allergy sections (hypothetical) is changed to historical; in the
rules lexicon "allergic to" and "adverse reaction to" mark a mention historical rather than negated. Negated
mentions in the section ("no known drug allergies to clozapine") stay negated.

### Requests and drugs named in discussion
* A **request to stop or reduce** a drug ("requesting to stop lithium", "wants to come off her olanzapine") is not a
  stop: the drug stays **current**, its action becomes a mention, and no stop or stop reason is recorded on that date.
  This is applied after any extraction type.
* A **request to try or start** a drug ("... and try lamotrigine", "requesting to start aripiprazole") is
  **hypothetical**: it adds no exposure.
* A drug named **in discussion or for comparison** is **hypothetical**: "weight gain associated with olanzapine", "a
  side effect also associated with clozapine", "unlike olanzapine", "similar to", "compared with", "as with". Only the
  drug right after the cue, so in "unlike olanzapine, aripiprazole has not caused weight gain" aripiprazole stays current.

The rules lexicon, medSpaCy's rules and the LLM prompt all follow this.

### "Other" side effects
A side effect the vocabulary does not know is still recorded when the note explicitly labels it as one: "one side
effect (blood dyscrasia)", "side effects such as hair thinning", "adverse reaction: rash", "hair thinning as a side
effect", "dizziness, a known side effect". It is named with the note's own words, **Other: blood dyscrasia**, and used
like any side effect (in the timeline, the exports and the classification of a course). Words that name a drug, a
known side effect (which keeps its own name) or nothing ("these", "none reported") are not recorded. The rules, the
medSpaCy service and LLM extraction (for a side effect name the vocabulary does not recognise) record them the same
way. Frequent "Other" descriptors are candidates for the vocabulary.

### Extraction status
The *Data & pipeline* page shows, under the project's counts, the notes read and mentions found by each extractor
(as recorded on them, e.g. `medspacy+rules-v1`). Notes read by a fallback, because medSpaCy or the LLM failed or
could not be reached (`… (medspacy-fallback)`, `… (llm-fallback)`), are labelled *Fallback*, with a warning; so are
notes read with another extraction type than the project's. What reads a fallback note depends on the type: the rules
for medSpaCy and LLM projects; for a hybrid, the base alone when the LLM fails, and the rules when a medSpaCy base
fails. The same is available at `GET /api/projects/{id}/extraction-summary`.

*View these notes* opens the Documents page filtered to *Failed or fallback*; the status filter also offers *Failed*
and *Fallback* on their own. A failed note shows why it failed and keeps its previous mentions until it is extracted
successfully. Owners can *Re-extract* just these notes (`POST /api/projects/{id}/reprocess?only=retry`); each note's
mentions are replaced when it succeeds.

### Typographic apostrophes
Notes typed in a word processor write "didn’t" rather than "didn't". Extraction reads a copy with plain apostrophes
(one character for one, so positions are unchanged) and shows the text as written; before, medSpaCy missed negations
such as "doesn’t take clozapine" and "didn’t include weight gain". The rules lexicon has no cues written with an
apostrophe ("didn't", "doesn't") in either form.

A finding denied in a sentence without a drug ("the other side effects did not include weight gain") is not carried
to the drug of the sentence before.

### Stops of unknown date
"Weight gain since stopping olanzapine", "low mood since coming off sertraline", "relapsed after stopping
quetiapine" or "sedation persists despite stopping olanzapine" describes what followed an earlier stop whose date the note does not give. Read as current, it would put a stop, and a day of exposure, on the note's
date. Both the rules lexicon and medSpaCy's rules mark such a mention **historical**: it adds no exposure, and any
stop reason it carries goes to the earlier course (see below). A stop on the note's own date ("olanzapine stopped
today") stays current.

What happens after a drug is stopped is recorded as such, not as its side effect or its response. When a mention
follows "since stopping", "since coming off", "after stopping" and the like, its sentence is read for:
* a side effect that **resolved** ("the tremor resolved after stopping haloperidol", "the sedation has eased"): a positive
  dechallenge, left as the extractor found it;
* a side effect that **persisted** ("the sedation has continued since stopping olanzapine", "still sedated since
  stopping", "sedation persists despite stopping olanzapine"): a negative dechallenge, kept on the drug as present.
  Each side effect is read in its own clause, so "the sedation persists but the tremor resolved" records one of each;
* a **relapse** or worsening ("relapsed after coming off olanzapine"), taken off the drug's response;
* an **improvement** ("much brighter since stopping sertraline"), likewise taken off its response;
* **withdrawal symptoms** ("dizzy since stopping venlafaxine, likely discontinuation symptoms"), taken off its side effects;
* a **new effect** that began after the stop ("weight gain since stopping olanzapine"), taken off its side effects.

A dechallenge, positive or negative, does not by itself give the stop reason: only a side effect named with the stop
does. These are recorded with the mention and shown with the course they follow, on the timeline (episode and note
tooltips, "After stopping: Sedation (resolved: positive dechallenge)"; on the historical mention that reports it, a
hollow side-effect triangle for a side effect that resolved and a filled one for one that persisted) and in the exports
(`after_stop` in mentions, `after_stopping` in episodes; in FHIR, the side effect's `AdverseEvent.outcome` is
`resolved` or `ongoing`). They go to a course
by the same rule as other outcomes from later notes, and do not change how a course is classified.

### Wording about a side effect
Words that say how a side effect is going describe the side effect, not the illness: in "the sedation has settled",
"tremor has not improved" or "sedation worse", "settled", "not improved" and "worse" are not the drug's response.
A response phrase within three words after a side effect, in the same clause, is read that way, whichever extractor
found the mention; the drug keeps a response only from other wording ("responded well to risperidone; the sedation has
settled"). "Settled", "resolved" or "subsided" after a side effect also mark it as no longer present, in medSpaCy as in
the rules lexicon, and medSpaCy's own "resolved" cues never mark a drug as not taken ("the tremor resolved after
haloperidol was reduced"). The cues are in `medspacy-service/rules.json` (`finding_context`, `not_for_drugs`).

A side effect named as the reason a drug is given is not that drug's side effect: in "metformin started for
antipsychotic-induced weight gain" or "propranolol prescribed to treat akathisia", whichever extractor read the note,
the weight gain and the akathisia are taken off metformin and propranolol ("for", "to treat", "to manage", "to help
with" and the like, after the drug and in the same clause). They are not given to another drug, since the note does not
say which; a side effect named with a drug ("procyclidine started for stiffness on haloperidol") stays that drug's, and
a stop, switch away or dose reduction keeps its reason ("stopped because of weight gain"). In medSpaCy, as in the rules
lexicon, a semicolon ends every cue's reach: "since stopping olanzapine; clozapine started" leaves clozapine current,
and "no aripiprazole; olanzapine continued" leaves olanzapine taken.

### Outcomes recalled in later notes
Historical mentions add no exposure, but they often say how an earlier course went: "olanzapine was stopped last
year due to weight gain", an allergy entry, or a review line "July 2020 – Dec 2020 – Haloperidol, partial
response". The response, side effects and stop reason of such a mention are added to the latest episode of the same
drug that began before it and ended at most two years before it (an allergy entry, carried forward for good, has
no such limit). A mention in a dated history line is placed by
its line's period, so it reaches the course it describes, and a linked response is dated within that course, so
the TRS date stays with the course. A stop reason is added only to a finished episode without one, and a relapse
recalled after a course stopped for non-adherence is not counted as the drug failing. Without a matching episode
nothing is added: no course is invented. The episode tooltip on the timeline and the `outcomes_from_later_notes`
column of the episodes export show how many later mentions added to an episode.

The mentions export says how each mention is used. `trajectory_use` is one of: `EXPOSURE` (counts as exposure);
`OUTCOME_ONLY` (adds its outcome to an earlier course, no exposure); or `NOT_COUNTED_` followed by the reason —
`COPIED` (counted in the earlier note it was copied from), `NEGATED`, `HYPOTHETICAL`, `HISTORICAL` (no outcome to
add), `NO_MATCHING_COURSE`, `RELAPSE_AFTER_NON_ADHERENCE` or `NO_EPISODE`. `episode_start` gives the start of the
episode an `EXPOSURE` or `OUTCOME_ONLY` mention belongs to; with the patient and `concept_id` it identifies the row in
the episodes export. The same rule builds the trajectories, so the two exports agree. On the demo data 28 of 301 episodes
gain an outcome this way.

### Copied text: older notes and letters pasted into a note
Clinicians often paste older notes, letters or email threads into a new note (for example a bundle of
correspondence, so the scanned originals never have to be reopened). Read as the new note's own text, their
medications and side effects would look current at the new note's date. MedTrajectory recognises such text by
content, whatever the note type:

* **Copied from an earlier uploaded note.** Each note is stored with fingerprints of its text (overlapping
  8-word sequences, thinned by winnowing). Before a note is extracted, the patient's earlier notes sharing
  fingerprints with it are aligned with it, and every shared stretch of at least `COPIES_MIN_WORDS` words (30)
  is found. A mention in such a stretch belongs to the original note, which has it already on its own date: it
  is kept (and shown) but left out of trajectories and episodes. Notes are not extracted in date order, so a
  note also re-checks the later notes that copy it.
* **Copy-forward.** Text copied from a note at most `COPIES_FORWARD_DAYS` days older (30) is treated as
  reaffirmed (yesterday's note edited and saved again), and its mentions count as fresh.
* **An older document whose original was never uploaded.** A stretch introduced by an email header
  ("-----Original Message-----", a From / Sent block) or a letter's "Dictated:", "Typed:", "Date of letter:"
  or "… dated <date>" line, dated more than `COPIES_FORWARD_DAYS` before the note, is placed on the timeline at
  its own date. Fields of the note itself, such as "Date of admission", are not treated as other documents.

The note viewer shades copied stretches (grey, with the original note in the tooltip) and pasted older
documents (amber), and the mention table says where each mention comes from. The mentions export has two
extra columns, `copied_from_note` and `source_date`. `COPIES_ENABLED=false` switches the detection off.

Notes uploaded before this feature have no fingerprints: **Re-run extraction** adds them first, then
re-extracts, so existing projects benefit without a new upload.

### Derived patterns (`medtraj-core/.../analytics`)
* **Episodes.** Dated observations of the same medication, from notes and prescription records, are merged
  when they are ≤ `maxGapDays` apart. An explicit stop or switch closes an episode. An episode near the end
  of follow-up is *ongoing*; otherwise it *lapses* `graceDays` after the last evidence.
* **Polypharmacy.**
  * *Antipsychotic*: two or more antipsychotics at once.
  * *Psychotropic*: at least `psychotropicThreshold` in-scope medications at once.
  * Overlaps shorter than `polypharmacyMinOverlapDays` count as cross-titration, not polypharmacy.
* **Treatment failure.** An antipsychotic stopped or switched after documented inadequate response,
  intolerance, or both. Switches after non-adherence and switches with no documented reason are reported
  separately and are not counted as failures.
* **Treatment-resistance criteria.** Inadequate response documented for `minTrialsForTrs` different
  non-clozapine antipsychotics. The tool then reports **clozapine start, trials before clozapine and
  clozapine delay** (days from meeting the criteria to starting clozapine), plus patients who meet the
  criteria but never start clozapine.
* **Cohort summary.** Medication exposure, documented response by drug, side effects, common switch
  sequences, first-line agents, trials per patient, antipsychotic combinations and discontinuation reasons.
  Counts between 1 and `suppressionThreshold − 1` are **suppressed**.

All assumptions are editable per project (*Settings & members*), shown alongside results, and
used consistently in the exports.

### Visualisation
* **Patient timeline.** A responsive, zoomable SVG with one lane per medication:
  * exposure episodes, with distinct markers for stopped, switched, lapsed and ongoing;
  * note mentions coloured by treatment response;
  * side-effect markers and prescription ticks;
  * historical, planned and declined mentions drawn as dashed circles;
  * a polypharmacy lane with shading, and a treatment-event lane.

  Hover any mark for details and click a note mention to open the highlighted source text.
  A table view of the episodes appears below the timeline.
* **Cohort overview.** KPI tiles, exposure and response charts, switch sequences, side effects and the
  assumptions used.
* **Cohort trajectories.** A 3D overview plus four linked views, all using the same colour per drug:
  * *3D treatment landscape*: one ribbon per medication, with time (months since first antipsychotic, or calendar
    time) across and the share or number of patients on it as height. Drag to rotate (or arrow keys; Shift for
    bigger steps), use the Angled / Front / Side / Above presets and zoom, and hover for a slice through every drug at
    that month. Drawn in SVG, so it needs no WebGL;
  * *Drug use over calendar time*: patients (or % of those in follow-up) on each of the most-used medications,
    month by month, with a follow-up strip underneath;
  * *Aligned from first antipsychotic*: % on each antipsychotic by months since each patient's first one, with
    the number still in follow-up;
  * *Treatment sequences*: a Sankey of 1st → 2nd → 3rd → 4th distinct antipsychotics;
  * *Individual patient timelines* (analysts only, audited): one compact row per patient with failures (▼),
    resistance criteria (◆) and polypharmacy, filterable (TRS, clozapine, polypharmacy, failure), sortable, in
    calendar time or aligned to first antipsychotic; click a row to open the full timeline.

  The population views apply the project's small-number suppression: counts below the threshold are hidden
  (lines break), small drugs fold into "Other" and small transitions are not drawn. Every chart has a table view.

### Research-ready exports (CSV)
`episodes`, `patterns`, `polypharmacy`, `patients` (per-patient metrics) and `mentions`.
The mentions export contains attributes and offsets but no note text; `copied_from_note` and `source_date`
say when a mention comes from copied text (see *Copied text* above).
With concept mappings switched on and a dictionary release chosen in the project's settings, any export can add
mapped codes (`?map=HP`, `?map=DMD`, …): it then comes as a `.zip` with the CSV, whose existing columns are unchanged
and followed by the mapped ones, and a `manifest.json` recording the releases used (see *Concept dictionary and FHIR*).

## Development

```bash
# Infrastructure only
docker compose up -d opensearch kafka postgres

# Back end (Java 21, Maven 3.9)
mvn -B verify                                   # builds all modules and runs the tests
export MEDTRAJ_JWT_SECRET=$(openssl rand -base64 48) MEDTRAJ_SERVICE_TOKEN=dev MEDTRAJ_ADMIN_PASSWORD=admin12345 \
       MEDTRAJ_DEMO_ENABLED=true MEDTRAJ_DEMO_USER_PASSWORD=demo12345
mvn -pl api-service spring-boot:run             # H2 in-memory unless DB_URL is set
mvn -pl extraction-service spring-boot:run

# Front end (Node 20+)
cd frontend && npm install && npm run dev       # http://localhost:5173, proxies /api to :8080
```

Regenerate the synthetic dataset with `python3 tools/generate_synthetic_data.py --patients 80 --seed 42`. A larger
cohort (for example `--patients 400`) keeps these 80 patients unchanged and adds patients who follow UK prescribing
patterns: the first antipsychotic is weighted towards aripiprazole, olanzapine and risperidone, and the next drug depends on why the last one stopped (aripiprazole after weight gain,
sedation or raised prolactin; a sedating drug after akathisia; olanzapine or amisulpride after a poor response). They
start up to 2024, with no records after November 2026, so the cohort views show clear pathways over calendar time.

About a quarter of the 80 patients have correspondence that copies older text: a clinic letter, an amended copy a few days
later, and a bundle that pastes the letter in with a forwarded email from an earlier date, one example of each case
in *Copied text* above. Twelve patients also have a "Medication review" that lists their past treatment as dated
lines under a "Current" line, built from their own prescribing records (among them SYN-0009, 0013 and 0015): its
past medications are labelled historical on the review's date (see *Medication histories* above). Each review also
has an allergies entry naming an earlier drug and its reaction (SYN-0013: "Drug allergies: Lurasidone – akathisia"),
written three ways ("b) Allergies and/or side effects", "Adverse drug reactions:", "Allergies / sensitivities"). The
reaction is added to that drug's earlier course as an outcome from a later note, without adding exposure (see
*Allergies and adverse reactions* and *Outcomes recalled in later notes* above); in the mentions export these rows
read `OUTCOME_ONLY`. Nine patients also have a progress note, a few months after one of their courses ended, saying
what happened since: a side effect resolving (SYN-0005, 0032), withdrawal symptoms (SYN-0015, 0023), a relapse
(SYN-0037, 0042), a new effect (SYN-0051, 0058) or an improvement (SYN-0068). It is shown with that course on the
timeline as "After stopping: …" (see *Stops of unknown date* above). Six more have a progress note during their
current course showing a request to stop it and try another drug (SYN-0030, 0033), drugs named only in discussion
(SYN-0040, 0047) or a labelled side effect the vocabulary lacks, recorded as "Other: …" (SYN-0052, 0053). Four more
have a progress note on a dechallenge (see *Stops of unknown date* above): a side effect that continued after the stop
(SYN-0010), one that persists despite it (SYN-0014), one sentence with one that settled and one that persisted
(SYN-0024), and one that eased (SYN-0031). Prescribing records follow a review
every 8-12 weeks for tablets, with the dose changed only at reviews, and the depot's own interval for injections.

For demos, **SYN-0013** has hand-written notes and records added to its simulated ones, so that one timeline shows
most of this:
* **Its simulated course:**
  * olanzapine, switched to lurasidone for sedation;
  * lurasidone, switched for lack of response;
  * risperidone, then a paliperidone depot.
* **Added within that course:**
  * weight gain on olanzapine;
  * sedation settling after the olanzapine stop (a positive dechallenge), while the weight gain persisted (a negative
    one);
  * akathisia on lurasidone, carried from the sentence before;
  * akathisia resolving after the lurasidone stop (a positive dechallenge);
  * a relapse recalled after the risperidone stop.
* **Its story extended from September 2024:**
  * paliperidone stops working despite confirmed adherence;
  * clozapine is discussed, then refused, and amisulpride fails;
  * clozapine starts in May 2025, long after the treatment-resistance criteria were met (clozapine delay);
  * hypersalivation on clozapine, carried from the sentence before;
  * aripiprazole augmentation (antipsychotic polypharmacy);
  * a clinic letter, its amended copy four days later, and a bundle that pastes the letter in with an older
    forwarded email;
  * a typographic apostrophe;
  * an "Other" side effect (night sweats);
  * a request to stop clozapine and try cariprazine;
  * olanzapine and clozapine named in discussion.

The additions come last in the files, so every other ID is unchanged. `ShowcasePatientTest` checks that SYN-0013
still shows all of this.

### Repository layout
```
medtraj-core/         extraction engine (nlp/) and trajectory analytics (analytics/), with unit tests
medtraj-common/       OpenSearch client, index mappings, document store, Kafka event records
api-service/          REST API, security, JPA entities, ingestion, analytics, exports, bootstrap
extraction-service/   Kafka worker, scope cache, LLM and hybrid extractors
frontend/             React UI (src/pages, src/components/Timeline.jsx)
sample-data/          synthetic notes.csv and medications.csv
tools/                synthetic data generator
docs/                 design notes, conceptual architecture and deployment diagram
```

### API overview
All endpoints are under `/api` and require a bearer token except `POST /api/auth/login` and the account-request endpoints (`/api/auth/registration`, `/api/auth/register`).

| Endpoint | Role |
|---|---|
| `GET /projects`, `GET /projects/{id}` | member |
| `POST /projects`, `DELETE /projects/{id}` | admin |
| `GET/PUT /projects/{id}/scope`, `PUT /projects/{id}/settings`, `PUT/DELETE /projects/{id}/members` | owner |
| `POST /projects/{id}/uploads/notes?mode=REPLACE\|APPEND`, `POST /projects/{id}/uploads/medications?mode=…`, `GET /projects/{id}/jobs`, `POST /projects/{id}/jobs/{jobId}/pause\|resume\|cancel` | analyst |
| `POST /projects/{id}/reprocess` | owner |
| `GET /projects/{id}/analytics/cohort`, `GET /projects/{id}/analytics/cohort-timelines`, `GET /projects/{id}/stats` | viewer |
| `GET /projects/{id}/analytics/patient-timelines?filter=&sort=&page=&size=` | analyst (audited) |
| `GET /projects/{id}/datasources`, `POST /projects/{id}/imports/preview`, `POST /projects/{id}/imports` (body: `dataSourceId`, `kind`, `sql`, `mode`) | analyst (audited) |
| `GET /projects/{id}/patients`, `GET /projects/{id}/patients/{pid}/trajectory` | analyst |
| `GET /projects/{id}/documents?q=&patientId=&status=`, `GET /projects/{id}/documents/{docId}` | analyst |
| `GET /projects/{id}/export/{episodes,patterns,polypharmacy,patients,mentions}.csv` | analyst |
| `GET /projects/{id}/export/{kind}.csv?map={system}` (mapped, `.zip`); `GET /projects/{id}/export/fhir/patient/{pid}`, `GET /projects/{id}/export/fhir.ndjson` | analyst (audited; mappings / FHIR flags) |
| `PUT /projects/{id}/dictionary-release` | owner |
| `GET /ontology`; `POST/PUT /ontology` | any user; admin to edit |
| `GET /vocabulary` (side effects and responses with their patterns, and the vocabulary version) | any user |
| `POST /vocabulary/side-effects`; `PUT/DELETE /vocabulary/concepts/{id}`, `PUT /vocabulary/concepts/{id}/active`, `POST /vocabulary/concepts/{id}/phrases`; `PUT /vocabulary/phrases/{id}/active`, `DELETE /vocabulary/phrases/{id}` | admin (audited) |
| `GET /dictionary/features`, `GET /dictionary/concepts` | any user |
| `GET /dictionary/systems`, `GET /dictionary/systems/{id}/codes?q=`, `GET /dictionary/mappings`, `GET /dictionary/releases`, `GET /dictionary/releases/{v}/open-release.zip`, `GET /dictionary/releases/{v}/fhir-package.tgz` | any user (mappings flag) |
| `POST /dictionary/systems/{id}/pack`, `POST /dictionary/systems/{id}/propose`, `POST /dictionary/releases`, `PUT /dictionary/releases/{v}/doi` | admin |
| `POST /dictionary/mappings` | admin or mapping reviewer |
| `POST /dictionary/mappings/{id}/review` | mapping reviewer |
| `GET/POST/PUT /admin/users` | admin |
| `GET /auth/registration`, `POST /auth/register` (account request: username, name, email, password, note) | anyone, without signing in (at most 5 an hour from one address) |
| `GET /admin/registrations`, `GET /admin/registrations/count`, `POST /admin/registrations/{id}/approve`, `POST /admin/registrations/{id}/reject` | admin (audited) |
| `GET/POST/PUT/DELETE /admin/datasources`, `POST /admin/datasources/{id}/test` | admin |

## Information governance notes
* Passwords and tokens can be supplied as files in `/run/secrets` (Docker or Swarm secrets) instead of environment
  variables. The Swarm deployment does this by default.
* Intended for **de-identified** data inside a trusted research environment.
  With the bundled Ollama, no text leaves the environment.
* The Compose file disables the OpenSearch security plugin for local development. For real data:
  * enable TLS and authentication on OpenSearch (`OPENSEARCH_USERNAME` / `OPENSEARCH_PASSWORD` are supported) and on Kafka;
  * keep `/internal/**` on the private network (nginx does not proxy it);
  * replace every secret in `.env`, set `MEDTRAJ_DEMO_ENABLED=false`, and front the stack with HTTPS.
* Patient-level views are restricted to analysts and are audited. Cohort outputs are suppressed by default (k = 10).
* The schema is managed with `ddl-auto=update` for the prototype. Introduce Flyway migrations before production use.

## Status and limitations
**Tested end to end.** `mvn verify` builds all modules and passes the unit tests: 44 across core, extraction and ingest.
The two services were then run against real OpenSearch 3.9 and Kafka 3.9 brokers. The checks covered:

* demo bootstrap, and a pipeline run of 1,978 notes with 0 failures;
* the cohort, trajectory, document and full-text search endpoints, and all five exports;
* role enforcement (viewer, analyst, owner and non-member);
* CSV validation and rejection reports;
* a scope change followed by re-processing, and recalculation after a settings change;
* the React UI in Chrome, including a browser upload.

This is a prototype for the 9-month Prototyping Phase. The rule-based extractor has been tuned on the
synthetic data and on the example phrasing in the tests; it **must be validated against clinician-annotated
notes** before any findings are relied upon, as planned in the evaluation (accuracy and completeness
relative to source data). Analytics are computed in memory per request (with caching by data version),
which suits cohorts of tens of thousands of patients. Larger deployments would precompute trajectories
in the pipeline.

## Licence
Copyright © the F3T project.

MedTrajectory is free software: you can redistribute it and/or modify it under the terms of the **GNU General Public
License version 3 only** (`GPL-3.0-only`), as published by the Free Software Foundation. It is distributed in the hope
that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A
PARTICULAR PURPOSE. See the `LICENSE` file for the full text.

The demo data in `sample-data/` is synthetic and is released under the same licence.

### Third-party software
MedTrajectory uses open-source libraries under GPL-3.0-compatible licences, among them Spring Boot, the Kafka and
OpenSearch clients, Jackson and HAPI FHIR (Apache-2.0), React, medSpaCy, spaCy, FastAPI, Lombok and the SQL Server JDBC driver
(MIT), the PostgreSQL JDBC driver (BSD-2-Clause) and the MariaDB JDBC driver (LGPL-2.1). Each keeps its own licence.
OpenSearch, Kafka, PostgreSQL and nginx run as separate services alongside MedTrajectory, under their own licences.

Not included:
* **The Oracle JDBC driver**, whose licence is not GPL-compatible. Add it yourself to import from Oracle (see *Import
  directly from a database*).
* **Language models** (for LLM extraction or synthetic notes, e.g. MedGemma). They are downloaded and run separately,
  under their own terms.
* **Terminologies** (HPO, Mondo, ChEBI, dm+d, and any licensed ones). Each site loads its own download, under that
  terminology's licence; a CI check stops licensed distribution files being committed.
