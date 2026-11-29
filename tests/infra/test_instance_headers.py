"""Ответы содержат фактические ID регистрации backend и gateway в Consul."""

import time
import uuid

import pytest

from cluster import instances

pytestmark = pytest.mark.usefixtures("stack_ready")


@pytest.mark.parametrize("path,service,header,status", [
    ("/movie-service/movies/genres", "movie-service", "X-Movie-Instance", 200),
    ("/oscar/operators/losers", "oscar-service", "X-Oscar-Instance", 200),
    ("/movie-service/movies/999999999999", "movie-service", "X-Movie-Instance", 400),
    ("/missing-route", None, None, 404),
])
def test_backend_and_gateway_publish_consul_ids(session, consul_url, gateway_url, path, service, header, status):
    response = session.get(f"{gateway_url}{path}", timeout=10)
    assert response.status_code == status
    gateways = {instance["ID"] for instance in instances(session, consul_url, "api-gateway")}
    assert response.headers["X-Gateway-Instance"] in gateways
    if service:
        backends = {instance["ID"] for instance in instances(session, consul_url, service)}
        assert response.headers[header] in backends
        assert response.headers["X-Instance"] == response.headers[header]


@pytest.mark.parametrize("path", ["/actuator/health", "/movie-service/actuator/health", "/oscar/actuator/health"])
def test_health_check_rejects_replaced_instance(session, gateway_url, path):
    response = session.get(f"{gateway_url}{path}", headers={"X-Consul-Check-Instance": "removed-instance"}, timeout=10)
    assert response.status_code == 503
    response = session.get(f"{gateway_url}{path}", timeout=10)
    assert response.status_code == 200


def test_consul_rejects_old_registration_on_reused_address(session, consul_url):
    active = instances(session, consul_url, "oscar-service")[0]
    old_id = "replaced-" + uuid.uuid4().hex
    registration = {
        "ID": old_id, "Name": "oscar-service", "Address": active["Address"], "Port": active["Port"],
        "Check": {
            "HTTP": f"http://{active['Address']}:{active['Port']}/oscar/actuator/health",
            "Header": {"X-Consul-Check-Instance": [old_id]}, "Interval": "1s", "Timeout": "2s",
        },
    }
    try:
        response = session.put(f"{consul_url}/v1/agent/service/register", json=registration, timeout=5)
        response.raise_for_status()
        deadline = time.monotonic() + 10
        while time.monotonic() < deadline:
            response = session.get(f"{consul_url}/v1/agent/checks", timeout=5)
            response.raise_for_status()
            check = response.json()[f"service:{old_id}"]
            if check["Status"] == "critical" and "503" in check["Output"]:
                break
            time.sleep(0.2)
        else:
            pytest.fail(f"Старая регистрация на живом IP не отклонена: {check}")
        passing = {instance["ID"] for instance in instances(session, consul_url, "oscar-service")}
        assert old_id not in passing and active["ID"] in passing
    finally:
        response = session.put(f"{consul_url}/v1/agent/service/deregister/{old_id}", timeout=5)
        response.raise_for_status()
