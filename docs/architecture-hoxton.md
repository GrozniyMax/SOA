# Архитектура: Hoxton и Consul

В проекте три Java-модуля на Spring Boot 2.3.12, Spring Cloud Hoxton.SR12,
Java 11: Movie, Oscar и API Gateway. Consul отвечает за service discovery,
встроенный DNS и централизованную конфигурацию KV.

## Потоки запросов

```text
Браузер / API → Nginx HTTPS :8444 / :8443 → Gateway HTTPS :8443
                                             ├─ Ribbon → Movie :8080
                                             └─ HAProxy :9090 → реплики Oscar :8081
Oscar → Feign + Spring Cloud LoadBalancer → Movie
```

- Nginx разрешает SRV `_api-gateway._tcp.service.consul`, обновляя пул gateway
  без перезапуска. Все экземпляры gateway публикуют порт HTTPS 8443.
- Gateway маршрутизирует `/movie-service/**` по service-id `movie-service`
  через Ribbon и Consul. `strip-prefix: false` сохраняет context-path Movie.
- `/oscar/**` идёт через URL `http://haproxy:9090/oscar`. HAProxy разрешает SRV
  `_oscar-service._tcp.service.consul` и заполняет до `${OSCAR_BACKEND_SLOTS}` backend-слотов (по умолчанию 100).
- Oscar вызывает Movie напрямую через Feign, Consul Discovery и Spring Cloud
  LoadBalancer. Ribbon в Oscar отключён, кэш LoadBalancer отключён.
- Для прямого вызова вне discovery можно задать `MOVIE_SERVICE_URL`.

## Service discovery и health-check

Spring Cloud Consul регистрирует Movie, Oscar и Gateway по IP контейнеров.
Число реплик задаётся `deploy.replicas`: `${MOVIE_REPLICAS:-1}`,
`${OSCAR_REPLICAS:-2}`, `${GATEWAY_REPLICAS:-1}`. Oscar — один сервис Compose,
все его контейнеры слушают 8081. ID всех приложений включает hostname и порт;
у Oscar этот же ID возвращается в `X-Instance`, у всех приложений — в `/actuator/info`.

Изменения `.env` применяются через `make scale`: Compose создаёт/удаляет
контейнеры, Consul отслеживает health-check и регистрацию, прокси получают
изменения DNS. `make scale` при изменении только числа реплик не пересоздаёт Consul, Nginx и HAProxy. После
изменения файла команду нужно выполнить явно; Compose не следит за `replicas`
в фоне. `make up` использует `--remove-orphans` и удаляет старые `oscar-1/2` при переходе
на единый сервис. Том PostgreSQL сохраняется.

HAProxy резервирует 100 DNS-слотов; `make scale` проверяет число Oscar на эту
ёмкость. Для увеличения резерва измените `OSCAR_BACKEND_SLOTS` и примените
`make up`. Остановка приложений graceful: до 20 секунд для текущих запросов,
`stop_grace_period: 30s` в Compose. Обновление DNS/клиентских пулов занимает
несколько секунд, поэтому при уменьшении возможны кратковременные ошибки.

Каждые 5 секунд Consul проверяет Actuator health с таймаутом 3 секунды:

| Сервис | Проверка |
|--------|----------|
| Movie | HTTP `/movie-service/actuator/health` |
| Oscar | HTTP `/oscar/actuator/health` |
| Gateway | HTTPS `/actuator/health` |

Для self-signed gateway в Compose включено `health-check-tls-skip-verify`.
Инстансы critical дольше 2 минут удаляются из каталога. Java-клиенты используют
`query-passing: true`, DNS — `only_passing = true`; maintenance также исключает
экземпляр из ротации. В `health-check-headers` передаётся
`X-Consul-Check-Instance` с ожидаемым ID. Фильтр health-endpoint сравнивает его
с реальным ID и возвращает 503 при несовпадении. Это исключает старые регистрации
после перезапуска Consul и переиспользования Docker IP новым контейнером.

## DNS

Consul слушает 8600/TCP и UDP. Зона `.consul` обслуживается самим Consul;
остальные запросы передаются DNS Docker `127.0.0.11`. Сервисные A-записи
`movie-service.service.consul` возвращают IP, а SRV содержат IP и порт
через адресные записи target. TTL — 5 секунд.

Consul, Nginx и HAProxy подключены к обычной и изолированной сети `discovery`.
В `discovery` у Consul фиксированный IP `10.203.253.2`, alias `discovery-dns`.
Это сохраняет адрес DNS-резолвера прокси при пересоздании контейнера Consul.
Сеть/IP можно переопределить через `DISCOVERY_DNS_SUBNET`/`DISCOVERY_DNS_ADDRESS`.

Порты HTTP 8500 и DNS 8600 опубликованы на хост. Прямой запрос:

```bash
dig @127.0.0.1 -p 8600 _oscar-service._tcp.service.consul SRV
```

Резолвер операционной системы хоста автоматически не меняется; для прозрачного
разрешения `.consul` нужно настроить forwarding этой зоны на `127.0.0.1:8600`.

## Конфигурация через Consul KV

`deploy/consul/config` содержит исходные YAML: `application.yml`,
`movie-service.yml`, `oscar-service.yml`, `api-gateway.yml`.
`consul-config` импортирует их в `config/<имя>/data` после появления Raft leader.
Java-сервисы зависят от успешного завершения импорта; Movie и Oscar также ждут
PostgreSQL. Consul работает как одиночный server с persistent volume
`consul-data`, а не как эфемерный dev-agent.

В Hoxton конфигурация загружается через `bootstrap.yml`:
`spring-cloud-starter-consul-config`, `format: YAML`, `prefix: config`,
`default-context: application`, `data-key: data`. Порядок: конфиг конкретного
сервиса, общий конфиг, локальные `application.yml`.
Env-плейсхолдеры передают параметры БД из окружения каждого контейнера.
Реплики одного приложения используют один внутренний порт на разных IP.

`make config-sync` повторно импортирует файлы, заменяя значения четырёх ключей.
Consul Config Watch включён по умолчанию. Для параметров, требующих пересоздания
ресурсов (порт, datasource), нужен перезапуск сервиса. KV сохраняется при
`make down`, удаляется вместе с БД при `make purge`.

В Compose включены fail-fast для KV и discovery. При автономной разработке
профиль `dev` отключает Consul ещё на bootstrap-фазе и использует H2.
`CONSUL_ENABLED=true` включает Consul в dev; его KV имеет приоритет над H2.
`CONSUL_CONFIG_ENABLED=false` отключает только чтение KV.

## Логи и ID в ответах

Compose монтирует `deploy/logs/<служба>` в `/logs` контейнеров. Java-сервисы
используют стандартное файловое логирование Boot с ротацией и Tomcat access-log
без буферизации. Hostname в имени файла разделяет логи реплик.
`InstanceHeaderFilter` дополнительно пишет одну INFO-запись `http.requests` в
application-лог и stdout при завершении каждого запроса: метод, URI без query,
HTTP-статус, `duration_ms`, фактический Consul ID. Запись выполняется в `finally`,
включая ранний отказ проверки ID и исключения до контроллера. Необработанное
исключение до отправки ответа логируется как 500 и продолжает распространяться
к стандартному error-handler контейнера. Вызовы Feign также видны во входящем
логе Movie.

Инфраструктурные контейнеры запускаются через `log-to-file.sh`: FIFO + `tee`
дублируют stdout/stderr в bind-mount и Docker logs. Исходный entrypoint выполняется
через `exec`, основной процесс получает сигналы Docker как PID 1. `log-init`
подготавливает каталоги и права non-root HAProxy до запуска остальных контейнеров.
Применение нового числа реплик не запускает эту одноразовую подготовку повторно.

Фильтр `InstanceHeaderFilter` в каждом Java-приложении читает фактический ID из
`ConsulAutoRegistration` и устанавливает сервисный заголовок (`X-Movie-Instance`,
`X-Oscar-Instance`, `X-Gateway-Instance`) до передачи запроса дальше.
Разные имена сохраняют ID backend и gateway при проксировании. Backend также
возвращает `X-Instance`. В dev без Consul используется нормализованный локальный ID.
Фильтр обрабатывает Actuator и ошибочные ответы; CORS expose-список включает ID.

## Особенности Java-стека

- Zuul и Ribbon требуют линейки Hoxton; сервисы используют `javax`, Hibernate 5.
- Корневой Gradle явно импортирует BOM Boot, Hoxton и Feign 10.12.
- Плагин Spring Boot 2.x не применяется из-за несовместимости с Gradle 8;
  `appDist` собирает classpath-дистрибутивы. Fat-jar не используется, чтобы
  сохранить `META-INF/spring.factories` каждого JAR и автоконфигурации.
- `-parameters` нужен для MapStruct и Spring MVC.
- Feign 10.12 поддерживает одноуровневое наследование: нужные методы
  `MovieServiceFeignClient` объявлены явно с `@RequestLine`/`@Headers`.
- Hibernate 5 bulk-update выбирает режиссёров подзапросом, без неявных join.
- Юнит-тесты запускаются с `spring.cloud.consul.enabled=false` и не требуют KV.

## Проверка

```bash
make build
make certs
make up
make scale      # применить *_REPLICAS из deploy/.env
make logs-files # следить за bind-mount логами
make test
make test-infra
```

Инфраструктурные тесты проверяют регистрации и HTTPS-порты, A/SRV по TCP/UDP,
наличие YAML в KV и загрузку общего конфига через `/actuator/info`, API-контракт,
прямой вызов Oscar → Movie, распределение запросов между Oscar, failover и
maintenance через Consul API. Тест реплик применяет рост и уменьшение всех
трёх приложений через `deploy.replicas`, сверяет SRV и фактические ID ответивших
экземпляров, проверяет сохранение контейнеров прокси и восстанавливает исходный масштаб.
Проверяются также реальные Consul ID в HTTP-заголовках и запись запросов в логи на хосте. Подробности: [tests/infra](../tests/infra/README.md).

Первичные источники: [Spring Cloud Consul 2.2.x](https://cloud.spring.io/spring-cloud-consul/2.2.x/reference/html/),
[DNS Consul](https://developer.hashicorp.com/consul/docs/reference/agent/configuration-file/dns).

Compose replicas: [Docker Deploy Specification](https://docs.docker.com/reference/compose-file/deploy/#replicas).
