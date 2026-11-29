# Две Docker-сети: выбираем интерфейс для внутренних протоколов Consul явно.
bind_addr = "{{ GetInterfaceIP \"eth0\" }}"

# Встроенный DNS Consul слушает 8600/TCP и UDP.
dns_config {
  only_passing = true
  service_ttl = {
    "*" = "5s"
  }
}

# Запросы за пределами .consul передаются встроенному DNS Docker.
recursors = ["127.0.0.11"]
server = true
bootstrap_expect = 1
node_name = "soa-consul"
data_dir = "/consul/data"
client_addr = "0.0.0.0"

ui_config {
  enabled = true
}
