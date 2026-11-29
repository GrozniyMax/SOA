"""Логи контейнеров доступны на хосте и пополняются сразу после запросов."""

from pathlib import Path
import time
import uuid

import pytest

from cluster import ROOT

pytestmark = pytest.mark.usefixtures("stack_ready")
LOGS = ROOT / "deploy/logs"


def contains_probe(directory, pattern, probe):
    for path in directory.glob(pattern):
        with path.open("rb") as stream:
            stream.seek(max(0, path.stat().st_size - 1024 * 1024))
            if probe.encode() in stream.read():
                return True
    return False


@pytest.mark.parametrize("service,path", [
    ("movie", "/movie-service/movies/genres"),
    ("oscar", "/oscar/operators/losers"),
])
def test_access_logs_written_in_real_time(session, gateway_url, service, path):
    probe = uuid.uuid4().hex
    response = session.get(f"{gateway_url}{path}?log_probe={probe}", timeout=10)
    response.raise_for_status()
    expected = [(LOGS / service, "access-*.log"), (LOGS / "gateway", "access-*.log"),
                (LOGS / "frontend", "frontend.log")]
    if service == "oscar":
        expected.append((LOGS / "haproxy", "haproxy.log"))
    deadline = time.monotonic() + 5
    while time.monotonic() < deadline:
        if all(contains_probe(directory, pattern, probe) for directory, pattern in expected):
            return
        time.sleep(0.1)
    pytest.fail(f"Запрос {probe} не появился во всех bind-mount access-логах: {expected}")


def test_application_and_infrastructure_files_present():
    for name in ("movie", "oscar", "gateway"):
        assert any(path.stat().st_size > 0 for path in (LOGS / name).glob("application-*.log")), name
    for name in ("postgres", "consul", "consul-config", "haproxy", "frontend"):
        assert (LOGS / name / f"{name}.log").stat().st_size > 0, name
