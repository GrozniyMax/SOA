#!/bin/sh
set -eu

: "${CONSUL_HOST:=consul}"
: "${CONSUL_PORT:=8500}"
MULE_HOME="${MULE_HOME:-/opt/mule}"
MULE_ID="mule-esb-${HOSTNAME:-unknown}"
MULE_ADDRESS="$(hostname -i | awk '{print $1}')"
MULE_HEAP_MIN_MB="${MULE_HEAP_MIN_MB:-128}"
MULE_HEAP_MAX_MB="${MULE_HEAP_MAX_MB:-512}"
MULE_METASPACE_MAX_MB="${MULE_METASPACE_MAX_MB:-256}"
MULE_PID=""

for heap_size in "$MULE_HEAP_MIN_MB" "$MULE_HEAP_MAX_MB" "$MULE_METASPACE_MAX_MB"; do
    case "$heap_size" in
        ''|*[!0-9]*) echo "Mule memory settings must be integer megabytes" >&2; exit 1 ;;
    esac
done

sed -i "s/^wrapper.java.initmemory=.*/wrapper.java.initmemory=${MULE_HEAP_MIN_MB}/" "${MULE_HOME}/conf/wrapper.conf"
sed -i "s/^wrapper.java.maxmemory=.*/wrapper.java.maxmemory=${MULE_HEAP_MAX_MB}/" "${MULE_HOME}/conf/wrapper.conf"
echo "wrapper.java.additional.1000=-XX:MaxMetaspaceSize=${MULE_METASPACE_MAX_MB}m" >> "${MULE_HOME}/conf/wrapper.conf"

deregister() {
    curl --silent --show-error --max-time 3 \
        --request PUT "http://${CONSUL_HOST}:${CONSUL_PORT}/v1/agent/service/deregister/${MULE_ID}" \
        >/dev/null || true
}

shutdown() {
    deregister
    if [ -n "$MULE_PID" ] && kill -0 "$MULE_PID" 2>/dev/null; then
        kill "$MULE_PID"
        wait "$MULE_PID" || true
    fi
}

trap shutdown INT TERM EXIT
"${MULE_HOME}/bin/mule" console &
MULE_PID=$!

until curl --fail --silent "http://127.0.0.1:8082/health" >/dev/null; do
    if ! kill -0 "$MULE_PID" 2>/dev/null; then
        wait "$MULE_PID"
        exit $?
    fi
    sleep 2
done

while ! curl --fail --silent --show-error --max-time 3 \
    --request PUT "http://${CONSUL_HOST}:${CONSUL_PORT}/v1/agent/service/register" \
    --header 'Content-Type: application/json' \
    --data "{\"Name\":\"mule-esb\",\"ID\":\"${MULE_ID}\",\"Address\":\"${MULE_ADDRESS}\",\"Port\":8082,\"Tags\":[\"rest\",\"soap-adapter\"],\"Check\":{\"HTTP\":\"http://${MULE_ADDRESS}:8082/health\",\"Interval\":\"10s\",\"Timeout\":\"3s\",\"DeregisterCriticalServiceAfter\":\"1m\"}}" \
    >/dev/null; do
    echo "Waiting for Consul registration API at ${CONSUL_HOST}:${CONSUL_PORT}"
    sleep 3
done

echo "Registered ${MULE_ID} at ${MULE_ADDRESS}:8082"
wait "$MULE_PID"
