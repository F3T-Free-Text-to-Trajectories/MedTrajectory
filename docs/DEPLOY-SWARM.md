# Deploying on Docker Swarm

This guide deploys MedTrajectory as a Docker stack using the images that CI publishes to Docker Hub.
For local development, keep using `docker compose up --build` with `docker-compose.yml`.

## What gets deployed

| Service | Replicas | Placement | Notes |
|---|---|---|---|
| `frontend` (nginx + React) | 1 per labelled node | nodes labelled `medtraj.web=true` | Publishes `HTTP_PORT` (default 8088) **only on those nodes** (host-mode port) |
| `api-service` | **1** | any node | Keep at 1: first-start bootstrap and the analytics cache assume a single instance |
| `extraction-service` | 2 (`EXTRACTION_REPLICAS`) | any node | Scale freely up to 6 (the Kafka partition count) |
| `opensearch`, `kafka`, `postgres` | 1 each | node labelled `medtraj.data=true` | Their volumes are local to that node, so they are pinned to it |

The stack uses two overlay networks:
* **`backend`** (encrypted) carries the databases, Kafka and service-to-service calls, including the `/internal` endpoint.
* **`frontend`** connects only nginx and the API.

Only nginx publishes a port.

Passwords and tokens are **Docker secrets**, mounted at `/run/secrets/<NAME>`. The Spring services read them
from there (configtree import), and Postgres reads its password via `POSTGRES_PASSWORD_FILE`. None of
them appear in environment variables, `docker inspect` output or the stack file.

| Secret | Used by |
|---|---|
| `medtraj_db_password` | postgres, api-service |
| `medtraj_jwt_secret` | api-service (signs login tokens) |
| `medtraj_service_token` | api-service, extraction-service |
| `medtraj_admin_password` | api-service (initial `admin` account, first start only) |
| `medtraj_demo_user_password` | api-service (demo `analyst`/`viewer` accounts, only if the demo is enabled) |

## Prerequisites

* Docker Engine **23.0 or newer** on every node (needed for `ulimits` in stack files). Run `docker swarm init` on the first manager and join the other nodes.
* The images are on Docker Hub. Your CI publishes `<namespace>/medtraj-api-service`, `medtraj-extraction-service` and `medtraj-frontend`.
* On the **data node only**, OpenSearch needs a kernel setting:
  ```bash
  sudo sysctl -w vm.max_map_count=262144
  echo 'vm.max_map_count=262144' | sudo tee /etc/sysctl.d/99-opensearch.conf
  ```
* Memory: the data node needs about 5 GB free; each application node needs about 3 GB.
* Encrypted overlay networks use IPsec. Allow IP protocol 50 (ESP) between nodes, as well as the usual
  Swarm ports (2377/tcp, 7946/tcp+udp, 4789/udp). If your environment cannot pass ESP, remove the
  `encrypted` option from the `backend` network in `docker-stack.yml`.

## First deployment

Run these on a **manager** node with a checkout of the repository.

```bash
# 1. Label the nodes
docker node ls
docker node update --label-add medtraj.data=true <node-name>   # holds the data volumes (good disk and memory)
docker node update --label-add medtraj.web=true <node-name>    # exposes the UI on port 8088 (can be the same node)
# On a single-node swarm, put both labels on the one node:
#   docker node update --label-add medtraj.data=true --label-add medtraj.web=true <node-name>

# 2. Settings
cp deploy/stack.env.example deploy/stack.env
#    edit DOCKERHUB_NAMESPACE (your Docker Hub user/org) and MEDTRAJ_VERSION (e.g. latest or 0.1.0)

# 3. Log in (recommended): the images are public, but authenticated pulls get a higher Docker Hub
#    rate limit (100/hour instead of 10/hour per IP). --with-registry-auth passes this to the nodes.
docker login

# 4. Create secrets and deploy
./deploy/swarm-deploy.sh
```

The script creates any secret that does not yet exist with a strong random value. It prints the
**admin password** and the demo password once, so store them in your password manager. It then runs:

```bash
docker stack deploy --with-registry-auth --prune --resolve-image always -c docker-stack.yml medtraj
```

To choose your own secret values instead, create them before running the script; existing secrets are kept:

```bash
printf '%s' 'my-admin-password' | docker secret create medtraj_admin_password -
```

## Checking the deployment

```bash
docker stack services medtraj          # every service should reach its desired replicas, e.g. 1/1 or 2/2
docker service ps medtraj_api-service --no-trunc
docker service logs -f medtraj_api-service
```

The first start takes 2–3 minutes: OpenSearch initialises, and the API creates the indices, topics and
schema and seeds the ontology. Before the services are ready, a few restarts of `api-service`,
`extraction-service` or `frontend` are normal, because Swarm does not order start-up; each one retries
until its dependencies are up. Then open `http://<web-node>:8088` (the node labelled `medtraj.web=true`) and sign in as `admin`.

### If a service does not come up

The deploy script stops before deploying when `deploy/stack.env` still has the placeholder Docker Hub
namespace, has Windows line endings, or no node carries the labels. It also warns about settings that
deploy but work badly: medSpaCy needed by the extraction mode but `MEDSPACY_REPLICAS=0`, the example
Ollama address left in `LLM_BASE_URL`, more note workers than queue partitions, or many replicas on one node.

| What you see | Cause and fix |
|---|---|
| `invalid reference format` | An image name is malformed. Check `DOCKERHUB_NAMESPACE` and `API_IMAGE` in `deploy/stack.env`; `docker stack config -c docker-stack.yml \| grep image:` shows what Docker will pull. |
| `frontend` at `0/1`, its tasks ending `Complete` again and again | The health check fails, so Swarm replaces a working container. If your `docker-stack.yml` predates December 2026 its check uses `http://localhost/`, which can resolve to IPv6 while nginx listens on IPv4: change it to `http://127.0.0.1/` and run the deploy script again. |
| `medspacy-service` at `0/0` | `MEDSPACY_REPLICAS=0` in `deploy/stack.env`, or a `docker-stack.yml` from before December 2026, when medSpaCy was off by default (its line reads `${MEDSPACY_REPLICAS:-0}`). |
| Every note shows `Fallback` | The extractor's service is unreachable: medSpaCy not running, or `LLM_BASE_URL`/`LLM_MODEL` wrong. `docker service logs medtraj_extraction-service` names the failing call. |

`docker service ps <service> --no-trunc` shows why each task stopped.

## Choosing which node exposes the UI

The frontend publishes its port in **host mode**, so port 8088 is open only on nodes labelled
`medtraj.web=true`. The other nodes do not listen on it at all, unlike Swarm's default routing mesh,
which opens a published port on every node.

```bash
docker node update --label-add medtraj.web=true node-a        # expose the UI on node-a
docker node update --label-rm medtraj.web node-a              # stop exposing it there
docker node update --label-add medtraj.web=true node-b        # ...and move it to node-b
```

The stack runs one nginx on each labelled node (global mode), and label changes take effect
immediately, with no redeploy needed. To serve from two nodes for resilience, label both and point your
load balancer or DNS at both. nginx reaches the API over the overlay network, so the API can run on any node.

When the frontend image is updated, the old container stops before the new one starts, because both
cannot bind the same port. Expect a few seconds of UI downtime per node. The API and workers keep running.

To restrict access further, for example to your institution's network, also firewall port 8088 on the
web node, or bind it behind your reverse proxy.

## Updating to a new version

1. Push to `main`, or tag a release (`git tag v0.2.0 && git push origin v0.2.0`), and wait for CI to publish the images.
2. Set `MEDTRAJ_VERSION` in `deploy/stack.env` (or leave `latest`).
3. Run `./deploy/swarm-deploy.sh` again.

Application services roll one task at a time, starting the new one first, and roll back automatically
if it fails its health check. Pinning `MEDTRAJ_VERSION` to a release or `sha-…` tag makes deployments
reproducible and rollbacks explicit.

## Adding a JDBC driver (Oracle)
The Oracle JDBC driver is not bundled, because its licence is not compatible with GPL-3.0. The API image loads any
driver jar in `/app/drivers`, so add it to your own image:

```dockerfile
FROM your-dockerhub-namespace/medtraj-api-service:latest
COPY ojdbc11.jar /app/drivers/
```

```bash
docker build -t your-registry/medtraj-api-service:latest-oracle .
docker push your-registry/medtraj-api-service:latest-oracle
# deploy/stack.env:  API_IMAGE=your-registry/medtraj-api-service:latest-oracle
./deploy/swarm-deploy.sh
```

`API_IMAGE` defaults to `${DOCKERHUB_NAMESPACE}/medtraj-api-service:${MEDTRAJ_VERSION}`; when you update MedTrajectory,
rebuild your image from the new version.

## Rotating a secret

Secrets cannot be edited in place. Create a new version, then point the service at it. For example, for the service token:

```bash
printf '%s' "$(openssl rand -base64 48)" | docker secret create medtraj_service_token_v2 -
docker service update \
  --secret-rm medtraj_service_token --secret-add source=medtraj_service_token_v2,target=MEDTRAJ_SERVICE_TOKEN \
  medtraj_api-service
docker service update \
  --secret-rm medtraj_service_token --secret-add source=medtraj_service_token_v2,target=MEDTRAJ_SERVICE_TOKEN \
  medtraj_extraction-service
```

Afterwards, update the secret name in `docker-stack.yml` so the next deploy does not revert it.
Do **not** rotate `medtraj_datasource_key` once database connections exist: it encrypts their stored passwords,
which would then need re-entering under *Admin → Databases*.
Rotating `medtraj_jwt_secret` signs everyone out. `medtraj_admin_password` is only used to create the
admin on first start; after that, change the password in the app under *Account*.

## Backups

Back up the three volumes on the data node (prefixed with the stack name):

* `medtraj_postgres-data`: accounts, projects, ontology, jobs and audit log. Use `pg_dump`, run in the postgres container.
* `medtraj_opensearch-data`: notes, mentions and records. Use OpenSearch snapshots, or a volume backup taken while the service is scaled to 0.
* `medtraj_kafka-data`: only in-flight pipeline messages, so a backup is optional.

```bash
docker exec $(docker ps -q -f name=medtraj_postgres) pg_dump -U medtraj medtraj > medtraj-$(date +%F).sql
```

## Before using real patient data

* Enable the OpenSearch security plugin (TLS and authentication) and set `OPENSEARCH_USERNAME` and
  `OPENSEARCH_PASSWORD` for both services. Enable TLS and SASL on Kafka.
* Put HTTPS in front of port 8088, for example with your organisation's load balancer or a Traefik or nginx
  service. Do not publish 8088 to the internet.
* Keep `MEDTRAJ_DEMO_ENABLED=false`.
* Replace Hibernate's `ddl-auto=update` with Flyway migrations before the schema needs to evolve under live data.

## Removing the stack

```bash
docker stack rm medtraj                 # keeps volumes and secrets
docker volume rm medtraj_postgres-data medtraj_opensearch-data medtraj_kafka-data   # on the data node; deletes all data
docker secret rm medtraj_db_password medtraj_jwt_secret medtraj_service_token medtraj_admin_password medtraj_demo_user_password
```

## Upgrading an existing deployment to the database-import release

This release adds one secret, `medtraj_datasource_key`. Run the deploy script as usual: it creates the new secret
and keeps the existing ones.

```bash
./deploy/swarm-deploy.sh
```

If you deploy with `docker stack deploy` directly instead, create the secret first:

```bash
printf '%s' "$(openssl rand -base64 48)" | docker secret create medtraj_datasource_key -
```

To reach a source database, the `api-service` containers must be able to connect to it over the network:
the overlay network allows outbound connections, but firewalls between the Swarm nodes and the database
server may need a rule for its port (for example 1433 for SQL Server).

### Source IDs are now required

Uploads and imports must now include a `note_id` / `record_id` column (the bundled `sample-data/` files have them).
Data loaded before this release has no source IDs. The first **Replace** import of each kind removes it, so to bring an
existing project up to date, re-import its notes and its medication records once with *Replace*. The demo project is
only seeded when it does not exist; to refresh it, upload `sample-data/notes.csv` and `sample-data/medications.csv`
with *Replace*.

