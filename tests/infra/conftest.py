"""Общие фикстуры инфраструктурных тестов lab3.

Базовые URL берутся из переменных окружения (значения по умолчанию
соответствуют deploy/.env.example). TLS у gateway/frontend — self-signed,
поэтому verify=False во всех запросах.
"""

import os
import time

import pytest
import requests
import urllib3

from cluster import SERVICES, configured_replicas, wait_instances

urllib3.disable_warnings(urllib3.exceptions.InsecureRequestWarning)

GATEWAY_URL = os.environ.get("GATEWAY_URL", "https://localhost:8443")
CONSUL_URL = os.environ.get("CONSUL_URL", "http://localhost:8500")
FRONTEND_URL = os.environ.get("FRONTEND_URL", "https://localhost:8444")


@pytest.fixture(scope="session")
def gateway_url():
    return GATEWAY_URL.rstrip("/")


@pytest.fixture(scope="session")
def consul_url():
    return CONSUL_URL.rstrip("/")


@pytest.fixture(scope="session")
def frontend_url():
    return FRONTEND_URL.rstrip("/")


@pytest.fixture(scope="session")
def session():
    """HTTP-сессия без верификации TLS (self-signed сертификат gateway)."""
    s = requests.Session()
    s.verify = False
    yield s
    s.close()


def wait_for(url, timeout=120, poll_interval=3, session=None):
    """Ждём успешного ответа URL."""
    s = session or requests
    deadline = time.monotonic() + timeout
    last_error = None
    while time.monotonic() < deadline:
        try:
            resp = s.get(url, verify=False, timeout=5)
            if resp.status_code == 200:
                return resp
            last_error = f"status {resp.status_code}"
        except requests.RequestException as exc:
            last_error = str(exc)
        time.sleep(poll_interval)
    raise TimeoutError(f"{url} не отвечает за {timeout}s: {last_error}")


@pytest.fixture(scope="session")
def replica_counts():
    return configured_replicas()


@pytest.fixture(scope="session")
def stack_ready(session, consul_url, gateway_url, replica_counts):
    """Число ожидаемых экземпляров берём из deploy.replicas текущего Compose."""
    if any(count == 0 for count in replica_counts.values()):
        pytest.skip("API-тесты требуют хотя бы одну реплику каждого приложения")
    for name, service in SERVICES.items():
        wait_instances(session, consul_url, service, replica_counts[name])
    for path in ("/movie-service/movies/genres", "/oscar/operators/losers"):
        wait_for(f"{gateway_url}{path}", timeout=120, session=session)
