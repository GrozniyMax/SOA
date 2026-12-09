#!/bin/sh
set -eu
export CONTAINER_LOG_FILE="/logs/mule-${HOSTNAME:-unknown}.log"
exec /bin/sh /log-to-file.sh /bin/sh /start-mule.sh
