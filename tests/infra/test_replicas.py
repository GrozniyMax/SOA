"""Изменение deploy.replicas обновляет весь маршрут без перезапуска прокси."""

import pytest

from cluster import SERVICES, apply_replicas, containers, wait_instances, wait_routing
from discovery_dns import lookup
import dns.rdatatype

pytestmark = pytest.mark.usefixtures("stack_ready")
PATHS = {"movie": "/movie-service/actuator/info", "oscar": "/oscar/actuator/info", "gateway": "/actuator/info"}


def test_replicas_scale_up_and_down(session, consul_url, gateway_url, replica_counts):
    # Обе операции используют deploy.replicas через make scale, без CLI --scale.
    infrastructure = {name: containers(name) for name in ("consul", "haproxy", "frontend")}
    larger = {name: count + 1 for name, count in replica_counts.items()}
    smaller = {name: max(1, count - 1) for name, count in replica_counts.items()}
    try:
        for counts in (larger, smaller):
            apply_replicas(counts)
            for name, service in SERVICES.items():
                registered = wait_instances(session, consul_url, service, counts[name])
                expected = {instance["ID"] for instance in registered}
                wait_routing(session, f"{gateway_url}{PATHS[name]}", expected, info=True)
                # SRV отражает актуальный набор адресов и портов после роста и уменьшения.
                records = lookup(f"_{service}._tcp.service.consul.", dns.rdatatype.SRV, tcp=True)
                actual = {(address.address, record.port) for record in records
                          for address in lookup(str(record.target), dns.rdatatype.A, tcp=True)}
                assert actual == {(instance["Address"], instance["Port"]) for instance in registered}
            assert {name: containers(name) for name in infrastructure} == infrastructure
            response = session.get(f"{gateway_url}/oscar/operators/losers", timeout=10)
            response.raise_for_status()  # Feign Oscar → Movie тоже использует актуальный Consul.
    finally:
        apply_replicas(replica_counts)
        for name, service in SERVICES.items():
            registered = wait_instances(session, consul_url, service, replica_counts[name])
            wait_routing(session, f"{gateway_url}{PATHS[name]}", {instance["ID"] for instance in registered}, info=True)
