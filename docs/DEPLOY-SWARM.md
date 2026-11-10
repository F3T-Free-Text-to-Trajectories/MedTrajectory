# Deploying on Docker Swarm

This guide deploys MedTrajectory as a Docker stack using the images that CI publishes to Docker Hub.
For local development, keep using `docker compose up --build` with `docker-compose.yml`.

## What gets deployed

| Service | Replicas | Placement | Notes |
|---|---|---|---|
| `frontend` (nginx + React) | 2 (`FRONTEND_REPLICAS`) | any node | Publishes `HTTP_PORT` (default 8088) on every node through the ingress mesh |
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
# 1. Label the node that will hold the data volumes (choose one with good disk and memory)
docker node ls
docker node update --label-add medtraj.data=true <node-name>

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
until its dependencies are up. Then open `http://<any-node>:8088` and sign in as `admin`.

## Updating to a new version

1. Push to `main`, or tag a release (`git tag v0.2.0 && git push origin v0.2.0`), and wait for CI to publish the images.
2. Set `MEDTRAJ_VERSION` in `deploy/stack.env` (or leave `latest`).
3. Run `./deploy/swarm-deploy.sh` again.

Application services roll one task at a time, starting the new one first, and roll back automatically
if it fails its health check. Pinning `MEDTRAJ_VERSION` to a release or `sha-…` tag makes deployments
reproducible and rollbacks explicit.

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
