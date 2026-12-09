#!/bin/sh
# Остальные образы стартуют от root; HAProxy сохраняет своего non-root пользователя.
set -eu
for name in postgres consul consul-config haproxy frontend movie mule oscar gateway; do
    mkdir -p "/logs/$name"
    chmod 755 "/logs/$name"
done
chown haproxy:haproxy /logs/haproxy
chmod 755 /logs
