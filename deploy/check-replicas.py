#!/usr/bin/env python3
"""Проверяет ёмкость DNS-backend HAProxy перед применением deploy.replicas."""

import json
import sys

config = json.load(sys.stdin)["services"]
replicas = config["oscar"]["deploy"]["replicas"]
try:
    slots = int(config["haproxy"]["environment"]["OSCAR_BACKEND_SLOTS"])
except ValueError:
    sys.exit("OSCAR_BACKEND_SLOTS должен быть целым положительным числом")
if slots < 1 or replicas > slots:
    sys.exit(
        f"Для {replicas} реплик Oscar недостаточно {slots} слотов HAProxy. "
        "Увеличьте OSCAR_BACKEND_SLOTS в deploy/.env и выполните make up."
    )

mule_replicas = config["mule"]["deploy"]["replicas"]
try:
    mule_slots = int(config["haproxy"]["environment"]["MULE_BACKEND_SLOTS"])
except ValueError:
    sys.exit("MULE_BACKEND_SLOTS должен быть целым положительным числом")
if mule_slots < 1 or mule_replicas > mule_slots:
    sys.exit(
        f"Для {mule_replicas} реплик Mule недостаточно {mule_slots} слотов HAProxy. "
        "Увеличьте MULE_BACKEND_SLOTS в deploy/.env и выполните make up."
    )
