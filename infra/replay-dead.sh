#!/usr/bin/env bash
# Puts events that failed every retry back into circulation, after the cause is fixed.
# Consumers that already handled one ignore it (inbox).
set -euo pipefail
cd "$(dirname "$0")/.."
dc() { docker compose --env-file .env -f infra/compose.yml exec -T rabbitmq "$@"; }
dc rabbitmq-plugins enable rabbitmq_shovel >/dev/null
# No destination key: each message keeps the routing key it was first published with.
dc rabbitmqctl set_parameter shovel replay-dead \
  '{"src-protocol":"amqp091","src-uri":"amqp://","src-queue":"telehealth.dead","dest-protocol":"amqp091","dest-uri":"amqp://","dest-exchange":"telehealth","src-delete-after":"queue-length"}'
echo "Replay started. Check: docker compose ... exec rabbitmq rabbitmqctl list_queues name messages"
