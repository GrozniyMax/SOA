"""Балансировка динамического набора реплик Oscar через Consul DNS."""

import json
from urllib.parse import quote

import pytest

from cluster import containers, instances, run, wait_instances, wait_routing

pytestmark = pytest.mark.usefixtures("stack_ready")


def test_haproxy_roundrobin_all_instances(session, consul_url, gateway_url):
    expected = {service["ID"] for service in instances(session, consul_url, "oscar-service")}
    wait_routing(session, f"{gateway_url}/oscar/operators/losers", expected)


def test_haproxy_follows_consul_maintenance(session, consul_url, gateway_url):
    expected = {service["ID"] for service in instances(session, consul_url, "oscar-service")}
    if len(expected) < 2:
        pytest.skip("Maintenance требует минимум две реплики Oscar")
    instance = sorted(expected)[-1]
    status_url = f"{consul_url}/v1/agent/service/maintenance/{quote(instance, safe='')}"
    try:
        response = session.put(status_url, params={"enable": "true", "reason": "infra test"}, timeout=5)
        response.raise_for_status()
        wait_routing(session, f"{gateway_url}/oscar/operators/losers", expected - {instance})
    finally:
        response = session.put(status_url, params={"enable": "false"}, timeout=5)
        response.raise_for_status()
    wait_routing(session, f"{gateway_url}/oscar/operators/losers", expected)


def test_haproxy_failover_single_instance(session, consul_url, gateway_url):
    services = instances(session, consul_url, "oscar-service")
    if len(services) < 2:
        pytest.skip("Failover требует минимум две реплики Oscar")
    container = sorted(containers("oscar"))[0]
    networks = json.loads(run("docker", "inspect", "--format", "{{json .NetworkSettings.Networks}}", container))
    addresses = {network["IPAddress"] for network in networks.values()}
    instance = next(service["ID"] for service in services if service["Address"] in addresses)
    expected = {service["ID"] for service in services}
    try:
        run("docker", "stop", container)
        wait_routing(session, f"{gateway_url}/oscar/operators/losers", expected - {instance})
    finally:
        run("docker", "start", container)
    wait_instances(session, consul_url, "oscar-service", len(expected))
    wait_routing(session, f"{gateway_url}/oscar/operators/losers", expected)
