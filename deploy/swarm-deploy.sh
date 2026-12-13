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
set -a
# shellcheck disable=SC1090
source "$ENV_FILE"
set +a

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

if ! docker node ls --filter "node.label=medtraj.data=true" --format '{{.Hostname}}' | grep -q .; then
  echo >&2
  echo "No node is labelled for the data services. Choose the node with the most disk and memory, then run:" >&2
  echo "  docker node update --label-add medtraj.data=true <node-name>" >&2
  exit 1
fi

if ! docker node ls --filter "node.label=medtraj.web=true" --format '{{.Hostname}}' | grep -q .; then
  echo >&2
  echo "No node is labelled to serve the UI. Label the node that should expose port ${HTTP_PORT:-8088}:" >&2
  echo "  docker node update --label-add medtraj.web=true <node-name>" >&2
  exit 1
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
