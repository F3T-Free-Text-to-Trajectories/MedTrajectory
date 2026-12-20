#!/usr/bin/env bash
# Deploys (or updates) MedTrajectory on a Docker Swarm.
#
#   ./deploy/swarm-deploy.sh             create missing secrets, then deploy/update the stack
#   ./deploy/swarm-deploy.sh secrets     only create missing secrets
#
# Run on a swarm manager. `docker login` first is recommended: the images are public, but
# authenticated pulls get a higher Docker Hub rate limit.
set -euo pipefail

cd "$(dirname "$0")/.."
ENV_FILE=deploy/stack.env

if [[ ! -f "$ENV_FILE" ]]; then
  echo "Missing $ENV_FILE. Copy deploy/stack.env.example to $ENV_FILE and edit it." >&2
  exit 1
fi
if grep -q $'\r' "$ENV_FILE"; then
  echo "$ENV_FILE has Windows line endings, which corrupt every setting (e.g. 'invalid reference format')." >&2
  echo "Fix with:  sed -i 's/\\r\$//' $ENV_FILE" >&2
  exit 1
fi
set -a
# shellcheck disable=SC1090
source "$ENV_FILE"
set +a

if [[ -z "${DOCKERHUB_NAMESPACE:-}" || "${DOCKERHUB_NAMESPACE}" == "your-dockerhub-namespace" ]]; then
  echo "Set DOCKERHUB_NAMESPACE in $ENV_FILE to the Docker Hub user or organisation that owns the medtraj-* images." >&2
  exit 1
fi

if [[ "$(docker info --format '{{.Swarm.ControlAvailable}}' 2>/dev/null)" != "true" ]]; then
  echo "This node is not a swarm manager. Run 'docker swarm init' (or run this on a manager)." >&2
  exit 1
fi

random_secret() { openssl rand -base64 "$1" | tr -d '\n=+/' | cut -c1-"$2"; }

# create_secret <name> <length> [print]
create_secret() {
  local name=$1 length=$2 print=${3:-}
  if docker secret inspect "$name" >/dev/null 2>&1; then
    echo "  secret $name exists (kept)"
    return
  fi
  local value
  value=$(random_secret 64 "$length")
  printf '%s' "$value" | docker secret create "$name" - >/dev/null
  if [[ -n "$print" ]]; then
    echo "  secret $name created: $value   <-- store this safely; it is not shown again"
  else
    echo "  secret $name created"
  fi
}

echo "Secrets:"
create_secret medtraj_db_password 32
create_secret medtraj_jwt_secret 64
create_secret medtraj_service_token 40
create_secret medtraj_admin_password 20 print
create_secret medtraj_demo_user_password 16 print
create_secret medtraj_datasource_key 64

[[ "${1:-}" == "secrets" ]] && exit 0

# nodes carrying a label (read from each node's spec, which works on every Docker version)
labelled() {
  local id
  for id in $(docker node ls -q); do
    docker node inspect --format "{{if eq (index .Spec.Labels \"$1\") \"true\"}}{{.Description.Hostname}}{{end}}" "$id"
  done | grep . || true
}
NODES=$(docker node ls --format '{{.Hostname}}')
NODE_COUNT=$(echo "$NODES" | grep -c .)
if [[ -z "$(labelled medtraj.data)" || -z "$(labelled medtraj.web)" ]]; then
  echo >&2
  if [[ "$NODE_COUNT" -eq 1 ]]; then
    echo "This swarm has one node; label it for the data services and the UI, then run this again:" >&2
    echo "  docker node update --label-add medtraj.data=true --label-add medtraj.web=true $NODES" >&2
  else
    [[ -z "$(labelled medtraj.data)" ]] && {
      echo "No node is labelled for the data services (OpenSearch, Kafka, Postgres)." >&2
      echo "If the stack ran before, label the node that holds its data volumes ('docker volume ls' there shows" >&2
      echo "${STACK_NAME:-medtraj}_opensearch-data etc.); otherwise choose the node with the most disk and memory:" >&2
      echo "  docker node update --label-add medtraj.data=true <node-name>" >&2
    }
    [[ -z "$(labelled medtraj.web)" ]] && {
      echo "No node is labelled to serve the UI. Label the node that should expose port ${HTTP_PORT:-8088}:" >&2
      echo "  docker node update --label-add medtraj.web=true <node-name>" >&2
    }
    echo "Nodes: $(echo "$NODES" | paste -sd' ' -)" >&2
  fi
  exit 1
fi

# settings that deploy but work badly: warn, do not stop
MODE=${EXTRACTION_MODE:-MEDSPACY}
warn() { echo "WARNING: $*" >&2; }
if [[ "${MEDSPACY_REPLICAS:-2}" -eq 0 ]] && { [[ "$MODE" == "MEDSPACY" ]] || { [[ "$MODE" == "HYBRID" ]] && [[ "${EXTRACTION_HYBRID_BASE:-RULES}" == "MEDSPACY" ]]; }; }; then
  warn "EXTRACTION_MODE=$MODE needs medSpaCy, but MEDSPACY_REPLICAS=0: every note will fall back to the rules. Set MEDSPACY_REPLICAS=2 (the default)."
fi
if [[ "$MODE" == "LLM" || "$MODE" == "HYBRID" ]] && [[ "${LLM_BASE_URL:-}" == *"ollama:11434"* ]]; then
  warn "LLM_BASE_URL is the example's Ollama address, and the stack runs no Ollama: every LLM call will fail. Point LLM_BASE_URL and LLM_MODEL at your model server."
fi
PARTITIONS=$(( ${LLM_PARALLEL_REQUESTS:-6} > 6 ? ${LLM_PARALLEL_REQUESTS:-6} : 6 ))
WORKERS=$(( ${EXTRACTION_REPLICAS:-2} * ${EXTRACTION_CONCURRENCY:-3} ))
if [[ "$WORKERS" -gt "$PARTITIONS" ]]; then
  warn "EXTRACTION_REPLICAS x EXTRACTION_CONCURRENCY = $WORKERS note workers, but notes are queued in $PARTITIONS partitions: $(( WORKERS - PARTITIONS )) workers will sit idle. To extract more notes at once with an LLM, raise LLM_PARALLEL_REQUESTS instead."
fi
if [[ "$NODE_COUNT" -eq 1 && $(( ${MEDSPACY_REPLICAS:-2} + ${EXTRACTION_REPLICAS:-2} )) -gt 6 ]]; then
  warn "One node runs MEDSPACY_REPLICAS=${MEDSPACY_REPLICAS:-2} and EXTRACTION_REPLICAS=${EXTRACTION_REPLICAS:-2} next to OpenSearch, Kafka and Postgres (each medSpaCy replica may use up to 1 GB). 2 of each is usually enough on one node."
fi

# the API image, unless stack.env names another (one built FROM it with an extra JDBC driver)
export API_IMAGE="${API_IMAGE:-${DOCKERHUB_NAMESPACE}/medtraj-api-service:${MEDTRAJ_VERSION:-latest}}"
echo "Deploying stack '${STACK_NAME:-medtraj}' with ${DOCKERHUB_NAMESPACE}/medtraj-*:${MEDTRAJ_VERSION:-latest} (API: ${API_IMAGE})"
docker stack deploy --with-registry-auth --prune --resolve-image always \
  -c docker-stack.yml "${STACK_NAME:-medtraj}"

echo
echo "Follow progress with:  docker stack services ${STACK_NAME:-medtraj}"
WEB_NODES=$(docker node ls --filter "node.label=medtraj.web=true" --format '{{.Hostname}}' | paste -sd, -)
echo "First start takes 2-3 minutes. The UI will be on port ${HTTP_PORT:-8088} of: ${WEB_NODES}"
