"""Каждый HTTP-запрос виден в application-логах и Docker stdout всех участвующих сервисов."""

import re
import time
import uuid

import pytest

from cluster import ROOT, compose, instances

pytestmark = pytest.mark.usefixtures("stack_ready")
LOGS = ROOT / "deploy/logs"


def snapshot():
    return {path: path.stat().st_size for name in ("movie", "oscar", "gateway")
            for path in (LOGS / name).glob("application-*.log")}


def wait_record(service, method, path, status, ids, offsets):
    pattern = re.compile(
        rf"HTTP method={method} path={re.escape(path)} status={status} duration_ms=\d+ "
        rf"instance=(?:{'|'.join(re.escape(value) for value in ids)})(?=\s|$)"
    )
    deadline = time.monotonic() + 5
    while time.monotonic() < deadline:
        for log in (LOGS / service).glob("application-*.log"):
            with log.open("rb") as stream:
                offset = offsets.get(log, 0)
                stream.seek(offset if log.stat().st_size >= offset else 0)
                match = pattern.search(stream.read().decode("utf-8", errors="replace"))
                if match:
                    return match.group(0)
        time.sleep(0.05)
    pytest.fail(f"Нет новой request-записи в application-логах {service}: {pattern.pattern}")


@pytest.mark.parametrize("method,path,backend,header,status,headers", [
    ("GET", "/movie-service/movies/genres", "movie", "X-Movie-Instance", 200, {}),
    ("POST", "/movie-service/movies/search", "movie", "X-Movie-Instance", 200, {}),
    ("GET", "/oscar/operators/losers", "oscar", "X-Oscar-Instance", 200, {}),
    ("GET", "/movie-service/missing-{probe}", "movie", "X-Movie-Instance", 404, {}),
    ("GET", "/oscar/missing-{probe}", "oscar", "X-Oscar-Instance", 404, {}),
    ("GET", "/missing-{probe}", None, None, 404, {}),
    ("GET", "/actuator/health", None, None, 200, {}),
    ("GET", "/movie-service/actuator/health", "movie", "X-Movie-Instance", 503,
     {"X-Consul-Check-Instance": "removed-instance"}),
])
def test_every_request_is_logged(session, consul_url, gateway_url, method, path, backend, header, status, headers):
    path = path.format(probe=uuid.uuid4().hex)
    offsets = snapshot()
    response = session.request(method, f"{gateway_url}{path}", headers=headers,
                               json={"filters": [], "page": 0, "size": 1} if method == "POST" else None, timeout=10)
    assert response.status_code == status
    expected = [("gateway", {response.headers["X-Gateway-Instance"]})]
    if backend:
        expected.append((backend, {response.headers[header]}))
    for service, ids in expected:
        record = wait_record(service, method, path, status, ids, offsets)
        assert record in compose("logs", "--no-color", "--since", "1m", service)
    if backend == "oscar" and status == 200:
        # Oscar обращается в Movie напрямую через Feign; этот POST также должен попасть в лог Movie.
        movie_ids = {service["ID"] for service in instances(session, consul_url, "movie-service")}
        record = wait_record("movie", "POST", "/movie-service/movies/search", 200, movie_ids, offsets)
        assert record in compose("logs", "--no-color", "--since", "1m", "movie")
