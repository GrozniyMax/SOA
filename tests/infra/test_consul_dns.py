"""DNS-провайдер Consul возвращает реальные адреса и порты passing-инстансов."""

import os

import dns.message
import dns.query
import dns.rcode
import dns.rdatatype
import pytest

pytestmark = pytest.mark.usefixtures("stack_ready")
DNS_HOST = os.environ.get("CONSUL_DNS_HOST", "127.0.0.1")
DNS_PORT = int(os.environ.get("CONSUL_DNS_PORT", "8600"))


def lookup(name, record_type, tcp):
    query = dns.message.make_query(name, record_type)
    send = dns.query.tcp if tcp else dns.query.udp
    response = send(query, DNS_HOST, port=DNS_PORT, timeout=5)
    assert response.rcode() == dns.rcode.NOERROR, response
    return [record for answer in response.answer
            if answer.rdtype == record_type for record in answer]


@pytest.mark.parametrize("tcp", [False, True], ids=["udp", "tcp"])
@pytest.mark.parametrize("name", ["movie-service", "oscar-service", "api-gateway"])
def test_dns_matches_passing_catalog(session, consul_url, name, tcp):
    response = session.get(f"{consul_url}/v1/health/service/{name}", params={"passing": "true"}, timeout=5)
    response.raise_for_status()
    expected = {(entry["Service"]["Address"], entry["Service"]["Port"]) for entry in response.json()}
    assert expected
    addresses = {record.address for record in lookup(f"{name}.service.consul.", dns.rdatatype.A, tcp)}
    assert addresses == {address for address, _ in expected}
    records = lookup(f"_{name}._tcp.service.consul.", dns.rdatatype.SRV, tcp)
    actual = {(address.address, record.port) for record in records
              for address in lookup(str(record.target), dns.rdatatype.A, tcp)}
    assert actual == expected
