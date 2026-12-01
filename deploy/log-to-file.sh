#!/bin/sh
# Дублирует stdout/stderr в bind-mount, сохраняя исходный entrypoint и PID 1.
set -eu
: "${CONTAINER_LOG_FILE:?CONTAINER_LOG_FILE must be set}"
: >> "$CONTAINER_LOG_FILE"
log_pipe=/tmp/soa-container-log.pipe
rm -f "$log_pipe"
mkfifo "$log_pipe"
tee -a "$CONTAINER_LOG_FILE" < "$log_pipe" &
exec "$@" > "$log_pipe" 2>&1
