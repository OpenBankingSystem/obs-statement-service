#!/usr/bin/env bash
# Creates the bank-fact topics consumed by statements and the statement quarantine topic.
# Production: three replicas, min ISR two, no unclean election. Ingest topics keep 30 days
# so either tier can catch up after an outage; quarantine keeps records until repaired.
# The operations and balances topics are owned by their producers; create them here only
# where those services do not provision them.
set -euo pipefail
topics_cli="${KAFKA_TOPICS_CLI:-${KAFKA_BIN_DIR:+$KAFKA_BIN_DIR/}kafka-topics.sh}"
bootstrap="${KAFKA_BOOTSTRAP_SERVERS:?Set KAFKA_BOOTSTRAP_SERVERS}"
replicas="${STATEMENT_TOPIC_REPLICAS:-3}"
min_isr="${STATEMENT_TOPIC_MIN_ISR:-2}"
partitions="${STATEMENT_TOPIC_PARTITIONS:-12}"
config=()
if [[ -n "${KAFKA_CLIENT_CONFIG:-}" ]]; then config=(--command-config "$KAFKA_CLIENT_CONFIG"); fi
create() {
  "$topics_cli" --bootstrap-server "$bootstrap" "${config[@]}" --create --if-not-exists --topic "$1" \
    --partitions "$2" --replication-factor "$replicas" --config "min.insync.replicas=$min_isr" \
    --config unclean.leader.election.enable=false --config cleanup.policy=delete --config "retention.ms=$3" \
    --config max.message.bytes=1048576
}
create obs.payment.account-operations.v1 "$partitions" 2592000000
create obs.account.day-balances.v1 "$partitions" 2592000000
create obs.statement.quarantine.v1 3 -1
