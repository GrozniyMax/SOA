# Инфраструктурные тесты

Проверяют работающий Compose-стек: Consul (discovery, DNS, KV), Movie, Oscar ×2,
Zuul, HAProxy и Nginx. Перед запуском выполните `make build`, `make certs`, `make up`.

```bash
python3 -m pip install -r tests/infra/requirements.txt
make test-infra
```

| Переменная | Значение по умолчанию |
|------------|-----------------------|
| `CONSUL_URL` | `http://localhost:8500` |
| `CONSUL_DNS_HOST` | `127.0.0.1` |
| `CONSUL_DNS_PORT` | `8600` |
| `GATEWAY_URL` | `https://localhost:8443` |
| `FRONTEND_URL` | `https://localhost:8444` |

- `test_consul.py`: Raft leader, passing-регистрации, два Oscar, HTTPS health-check gateway.
- `test_consul_dns.py`: A и SRV всех сервисов по UDP и TCP совпадают с passing-каталогом.
- `test_consul_config.py`: YAML четырёх ключей KV, фактическая загрузка общего конфига всеми Java-приложениями.
- `test_gateway.py`: маршруты Zuul и Nginx, включая прямой вызов Oscar → Movie.
- `test_api_compat.py`: CRUD и ошибки API лабы №2.
- `test_haproxy.py`: round-robin, failover при остановке Oscar и исключение из DNS через maintenance Consul.

Тесты HAProxy временно останавливают `oscar-2` и включают maintenance; состояние
восстанавливается в `finally`. Тесты запускайте последовательно. TLS self-signed,
проверка сертификатов в HTTP-сессии отключена. `stack_ready` ждёт passing-инстансы
всех сервисов, затем успешные запросы к API.
