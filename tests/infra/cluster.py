"""Управление тестовым Compose-стеком и ожидание обновлений Consul/прокси."""

import json
import os
from pathlib import Path
import subprocess
import time

import pytest
import requests

ROOT = Path(__file__).resolve().parents[2]
COMPOSE = ["docker", "compose", "-f", "deploy/docker-compose.yml", "--env-file", "deploy/.env"]
SERVICES = {"movie": "movie-service", "oscar": "oscar-service", "gateway": "api-gateway"}


def run(*args, env=None):
    return subprocess.run(args, cwd=ROOT, env=env, check=True, capture_output=True, text=True, timeout=180).stdout


def compose(*args):
    return run(*COMPOSE, *args)


def configured_replicas():
    config = json.loads(compose("config", "--format", "json"))
    return {name: config["services"][name].get("deploy", {}).get("replicas", 1) for name in SERVICES}


def containers(service):
    return set(compose("ps", "--all", "--quiet", service).split())


def instances(session, consul_url, name):
    response = session.get(f"{consul_url}/v1/health/service/{name}", params={"passing": "true"}, timeout=5)
    response.raise_for_status()
    return [entry["Service"] for entry in response.json()]


def wait_instances(session, consul_url, name, count, timeout=180):
    deadline = time.monotonic() + timeout
    observed = []
    while time.monotonic() < deadline:
        try:
            observed = instances(session, consul_url, name)
            if len(observed) == count:
                return observed
        except requests.RequestException:
            pass
        time.sleep(1)
    pytest.fail(f"{name}: ожидалось {count} passing-инстансов, получено {len(observed)}")


def wait_routing(session, url, expected, info=False, timeout=90):
    deadline = time.monotonic() + timeout
    observed = set()
    while time.monotonic() < deadline:
        try:
            responses = [session.get(url, timeout=5) for _ in range(max(6, len(expected) * 4))]
            observed = {(response.status_code, response.json().get("instance-id") if info and response.status_code == 200
                         else response.headers.get("X-Instance")) for response in responses}
            if observed == {(200, instance) for instance in expected}:
                return
        except (requests.RequestException, ValueError) as error:
            observed = str(error)
        time.sleep(2)
    pytest.fail(f"{url}: ожидались {expected}, последние ответы: {observed}")


def apply_replicas(counts):
    env = dict(os.environ, **{f"{name.upper()}_REPLICAS": str(count) for name, count in counts.items()})
    run("make", "scale", env=env)
