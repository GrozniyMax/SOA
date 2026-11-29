"""Запросы к опубликованному DNS Consul по TCP/UDP."""

import os

import dns.message
import dns.query
import dns.rcode

DNS_HOST = os.environ.get("CONSUL_DNS_HOST", "127.0.0.1")
DNS_PORT = int(os.environ.get("CONSUL_DNS_PORT", "8600"))


def lookup(name, record_type, tcp):
    query = dns.message.make_query(name, record_type)
    send = dns.query.tcp if tcp else dns.query.udp
    response = send(query, DNS_HOST, port=DNS_PORT, timeout=5)
    assert response.rcode() == dns.rcode.NOERROR, response
    return [record for answer in response.answer
            if answer.rdtype == record_type for record in answer]
