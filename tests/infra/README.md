# Инфраструктурные тесты

Проверяют работающий Compose-стек: Consul (discovery, DNS, KV), Movie, реплики Oscar,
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

- `test_consul.py`: Raft leader, passing-регистрации, заданное число Oscar, HTTPS health-check gateway.
- `test_consul_dns.py`: A и SRV всех сервисов по UDP и TCP совпадают с passing-каталогом.
- `test_consul_config.py`: YAML четырёх ключей KV, фактическая загрузка общего конфига всеми Java-приложениями.
- `test_request_logs.py`: свежие записи каждого GET/POST, ошибок и Actuator в application-логах и Docker stdout; также прямой Feign-вызов Oscar → Movie.
- `test_bind_logs.py`: файлы на хосте и появление запросов в access-логах backend/gateway/Nginx/HAProxy за 5 секунд.
- `test_instance_headers.py`: ID backend/gateway в заголовках совпадают с Consul, включая ошибки.
- `test_gateway.py`: маршруты Zuul и Nginx, включая прямой вызов Oscar → Movie.
- `test_api_compat.py`: CRUD и ошибки API лабы №2.
- `test_haproxy.py`: round-robin, failover при остановке Oscar и исключение из DNS через maintenance Consul.

- `test_replicas.py`: рост и уменьшение всех трёх приложений через `make scale` / `deploy.replicas`; сверка SRV и ID реально ответивших реплик; Consul/Nginx/HAProxy не пересоздаются.

Ожидаемое число экземпляров берётся из `docker compose config`, с учётом `.env`
и `deploy.replicas`. Тесты HAProxy выбирают существующую реплику Oscar,
временно останавливают её и включают maintenance; при одной реплике эти две
проверки пропускаются. Тест реплик временно увеличивает/уменьшает масштаб
всех приложений, затем восстанавливает исходные значения в `finally`. Тесты запускайте последовательно. TLS self-signed,
проверка сертификатов в HTTP-сессии отключена. `stack_ready` ждёт passing-инстансы
всех сервисов, затем успешные запросы к API.

Для теста роста нужен хотя бы один свободный слот `OSCAR_BACKEND_SLOTS`. При
нулевом числе реплик любого приложения API-тесты пропускаются.
