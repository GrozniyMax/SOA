"""Регистрация, HTTP health-check и HTTPS-порт gateway в Consul."""

import pytest

pytestmark = pytest.mark.usefixtures("stack_ready")


def passing_services(session, consul_url, name):
    response = session.get(
        f"{consul_url}/v1/health/service/{name}",
        params={"passing": "true"}, timeout=5,
    )
    response.raise_for_status()
    return [entry["Service"] for entry in response.json()]


def test_consul_has_leader(session, consul_url):
    response = session.get(f"{consul_url}/v1/status/leader", timeout=5)
    response.raise_for_status()
    assert response.json()


def test_movie_service_registered_passing(session, consul_url):
    services = passing_services(session, consul_url, "movie-service")
    assert services
    assert all(service["Address"] and service["Port"] == 8080 for service in services)


def test_gateway_instances_publish_https_port(session, consul_url):
    services = passing_services(session, consul_url, "api-gateway")
    assert services
    assert len({service["Address"] for service in services}) == len(services)
    checks_response = session.get(f"{consul_url}/v1/agent/checks", timeout=5)
    checks_response.raise_for_status()
    checks = checks_response.json().values()
    for service in services:
        assert service["Port"] == 8443
        health_checks = [check for check in checks if check["ServiceID"] == service["ID"]]
        assert "secure=true" in service["Tags"]
        # Consul 1.21 возвращает пустой Definition, URL доступен в результате проверки.
        expected_url = f"HTTP GET https://{service['Address']}:8443/actuator/health:"
        assert any(check["Type"] == "http" and check["Status"] == "passing"
                   and check["Output"].startswith(expected_url) for check in health_checks)


def test_oscar_service_two_passing_instances(session, consul_url):
    services = passing_services(session, consul_url, "oscar-service")
    assert {service["ID"]: service["Port"] for service in services} == {
        "oscar-service-1": 8081, "oscar-service-2": 8082,
    }
