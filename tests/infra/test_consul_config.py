"""YAML в Consul KV и фактическая загрузка конфигурации приложениями."""

import pytest
import yaml

pytestmark = pytest.mark.usefixtures("stack_ready")


@pytest.mark.parametrize("name", ["application", "movie-service", "oscar-service", "api-gateway"])
def test_yaml_config_in_kv(session, consul_url, name):
    response = session.get(f"{consul_url}/v1/kv/config/{name}/data", params={"raw": "true"}, timeout=5)
    response.raise_for_status()
    config = yaml.safe_load(response.content)
    assert isinstance(config, dict) and config
    if name in {"movie-service", "oscar-service"}:
        assert config["spring"]["datasource"]["url"]
        assert config["server"]["port"]
    elif name == "api-gateway":
        assert config["zuul"]["routes"]["movie-service"]["service-id"] == "movie-service"


@pytest.mark.parametrize("path", ["/actuator/info", "/movie-service/actuator/info", "/oscar/actuator/info"])
def test_applications_loaded_shared_kv_config(session, gateway_url, path):
    response = session.get(f"{gateway_url}{path}", timeout=10)
    response.raise_for_status()
    assert response.json()["config-source"] == "consul-kv"
