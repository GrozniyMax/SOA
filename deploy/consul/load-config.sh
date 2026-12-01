#!/bin/sh
# Загружает исходные YAML в KV. Повторный запуск обновляет те же ключи.
set -eu
for name in application movie-service oscar-service api-gateway; do
    consul kv put "config/$name/data" "@/config/$name.yml"
done
