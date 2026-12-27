#!/usr/bin/env bash
set -euo pipefail
statement_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# Docker Desktop on macOS exposes a different host socket than the path inside the Linux VM.
if [[ "$(uname -s)" == "Darwin" ]]; then
  export TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE="${TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE:-/var/run/docker.sock}"
  if [[ -z "${DOCKER_HOST:-}" ]]; then
    export DOCKER_HOST="$(docker context inspect --format '{{.Endpoints.docker.Host}}')"
  fi
fi
mvn -B -ntp -f "$statement_root/../obs-tls/pom.xml" install -DskipTests
mvn -B -ntp -f "$statement_root/pom.xml" verify
