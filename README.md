# SOA Lab — Movie Collection Service + Oscar Service

Два веб-сервиса (Spring Boot, DDD) по OpenAPI-спецификациям, API Gateway
(Zuul + Ribbon), два экземпляра Oscar за HAProxy и Nginx с SPA.
**Consul отвечает за service discovery, DNS и централизованную конфигурацию KV.**

Java-стек: **Spring Boot 2.3.12 + Spring Cloud Hoxton.SR12 + Java 11**.
Hoxton сохранён ради Zuul и Ribbon; см. [архитектуру](docs/architecture-hoxton.md).

## Архитектура

Мультимодульный Gradle-проект (Kotlin DSL). В сборке участвуют три Java-модуля:
`movie-service`, `oscar-service`, `api-gateway`. Версии зависимостей задаются
BOM-ами в корневом `build.gradle.kts`. Упаковка — `appDist`:
`build/dist/lib` со всеми JAR, запуск `java -cp "lib/*" MainClass`.

| Компонент | Назначение | Порт |
|-----------|------------|------|
| `movie-service` | CRUD и поиск Movie, context-path `/movie-service` | 8080 внутри сети |
| `oscar-service` ×2 | Операции с Оскарами, Feign-клиент Movie, context-path `/oscar` | 8081 / 8082 внутри сети |
| `api-gateway` | Zuul Proxy, Ribbon и Consul Discovery | 8443 HTTPS внутри сети |
| `consul` | Реестр, HTTP health-check, DNS, KV и UI | 8500 HTTP, 8600 TCP/UDP |
| `consul-config` | Одноразовая загрузка YAML в KV перед запуском приложений | — |
| `haproxy` | Round-robin по экземплярам Oscar из Consul DNS | 9090 внутри сети, stats 8404 |
| `frontend` | Nginx: SPA, HTTPS и балансировка экземпляров gateway | 8444 SPA, 8443 API |

```text
Клиенты → Nginx HTTPS :8444 / :8443 → Gateway (Zuul) HTTPS :8443
                                      ├─ /movie-service/** → Ribbon → Movie :8080
                                      └─ /oscar/** → HAProxy :9090 → Oscar :8081 / :8082
Oscar → Feign + Spring Cloud LoadBalancer → Movie
Movie, Oscar, Gateway → Consul :8500 (регистрация, discovery, конфигурация KV)
Nginx, HAProxy → Consul :8600 (DNS SRV и A)
```

Gateway использует service-id `movie-service` в нижнем регистре, как в Consul.
Oscar выбирает Movie через Spring Cloud LoadBalancer и Consul HTTP API, без
обхода через gateway. `query-passing: true` исключает нездоровые экземпляры.
Для локального вызова можно задать `MOVIE_SERVICE_URL` и `MOVIE_SERVICE_PATH`.

## Consul DNS

Встроенный DNS Consul публикует адреса и порты здоровых экземпляров в зоне
`.consul`. `dns_config.only_passing = true` исключает warning/critical и
maintenance. TTL записей и время обновления DNS в прокси — 5 секунд.

- Nginx получает gateway через SRV `_api-gateway._tcp.service.consul`.
- HAProxy получает Oscar через SRV `_oscar-service._tcp.service.consul`;
  разные порты 8081/8082 сохраняются в записях.
- A-записи доступны по `<имя-сервиса>.service.consul`.
- Consul имеет фиксированный адрес в изолированной сети `discovery`;
  прокси используют его alias `discovery-dns:8600`. Адрес сохраняется при
  пересоздании контейнера. Внешние DNS-запросы передаются Docker DNS `127.0.0.11`.

Проверка с хоста (пакет `dnsutils` / `bind-tools`):

```bash
dig @127.0.0.1 -p 8600 movie-service.service.consul A
dig @127.0.0.1 -p 8600 _oscar-service._tcp.service.consul SRV
dig @127.0.0.1 -p 8600 _api-gateway._tcp.service.consul SRV +tcp
```

Порт 8600 опубликован по TCP и UDP. Системный DNS хоста не меняется:
для обычного `curl http://movie-service.service.consul` вне Compose потребуется
настроить forwarding зоны `.consul` на `127.0.0.1:8600` в локальном резолвере.

Consul проверяет HTTP `/movie-service/actuator/health`, `/oscar/actuator/health`
и HTTPS `/actuator/health` gateway каждые 5 секунд. Для self-signed сертификата
стенда у gateway задан `CONSUL_TLS_SKIP_VERIFY=true`. Инстансы, остающиеся
critical дольше 2 минут, удаляются из реестра.

## Централизованная конфигурация (Consul KV)

Источник начальных настроек — `deploy/consul/config/*.yml`:

| Файл | Ключ Consul KV | Содержимое |
|------|----------------|------------|
| `application.yml` | `config/application/data` | Общие JPA/Actuator-настройки |
| `movie-service.yml` | `config/movie-service/data` | PostgreSQL, порт, context-path, CORS |
| `oscar-service.yml` | `config/oscar-service/data` | PostgreSQL, порт, Feign и CORS |
| `api-gateway.yml` | `config/api-gateway/data` | Маршруты Zuul и таймауты Ribbon |

`consul-config` ждёт Raft leader и импортирует YAML. Приложения ждут успешного
импорта. В Boot 2.3/Hoxton `spring-cloud-starter-consul-config` читает KV через
`bootstrap.yml`, `format: YAML`, `data-key: data`; `spring.config.import` не нужен.
В Compose ошибки загрузки и регистрации останавливают старт (fail-fast).

Значения KV имеют приоритет над локальным `application.yml`. Env-переменные
подставляются в плейсхолдеры `${OSCAR_PORT:8081}`, `${MOVIE_DB_URL:...}` и т. п.,
поэтому `oscar-2` получает порт 8082 из своего окружения. Consul Config Watch
включён по умолчанию; для смены порта, datasource и других параметров,
требующих пересоздания ресурсов, перезапустите соответствующее приложение.

После правок файлов загрузите их в KV без пересборки образов:

```bash
make config-sync
```

Повторный импорт обновляет четыре ключа из файлов; ручные изменения этих ключей
в UI будут заменены. Данные KV сохраняются в volume `consul-data` при обычном
`make down`. `make purge` удаляет и данные Consul, и БД.
Проверить загрузку KV приложением можно по `config-source: consul-kv` в
`/actuator/info`, `/movie-service/actuator/info`, `/oscar/actuator/info` через API.

Для автономной разработки используйте `SPRING_PROFILES_ACTIVE=dev`: H2,
Consul отключён в `bootstrap-dev.yml`. Чтобы подключить Consul и в dev,
задайте `CONSUL_ENABLED=true` и учитывайте приоритет KV над локальным H2.
Без dev локальные настройки служат fallback при недоступности Consul;
полностью отключить его можно через `CONSUL_ENABLED=false`.

Основные переменные (шаблон `deploy/.env.example`):

| Переменная | Назначение / значение по умолчанию |
|------------|-----------------------------------|
| `CONSUL_HTTP_PORT` / `CONSUL_DNS_PORT` | Публикация HTTP/UI и DNS: 8500 / 8600 |
| `CONSUL_HOST` / `CONSUL_PORT` | Адрес агента для Java: `localhost:8500`; Compose задаёт `consul:8500` |
| `CONSUL_CONFIG_ENABLED` | Загрузка KV, `true` |
| `DISCOVERY_DNS_SUBNET` / `DISCOVERY_DNS_ADDRESS` | Сеть DNS `10.203.253.0/28`, адрес Consul `10.203.253.2` |
| `GATEWAY_PORT` / `FRONTEND_PORT` / `HAPROXY_STATS_PORT` | 8443 / 8444 / 8404 |
| `DB_USERNAME` / `DB_PASSWORD` | Учётные данные PostgreSQL |
| `KEYSTORE_PASSWORD` | Пароль keystore, `changeit` |
| `MOVIE_JAVA_OPTIONS` / `OSCAR_JAVA_OPTIONS` / `GATEWAY_JAVA_OPTIONS` | JVM-параметры через `_JAVA_OPTIONS` |

Per-instance: `MOVIE_PORT`, `OSCAR_PORT`, `INSTANCE_ID`, `MOVIE_DB_*`,
`OSCAR_DB_*`, `MOVIE_SERVICE_PATH` и `MOVIE_HUMILIATE_BATCH_SIZE`.

## API и эндпоинты

Спецификации: `openapi/movie-service.yaml`, `openapi/oscar-service.yaml`.
Через gateway к movie-service: `https://localhost:8443/movie-service/...`,
к oscar-service: `https://localhost:8443/oscar/...`.

**movie-service** (context-path `/movie-service`):
- `POST /movies` — создать фильм (201 + Location)
- `POST /movies/search` — выборка: фильтры + сортировка + пагинация в теле
- `GET /movies/{id}` / `PUT /movies/{id}` / `DELETE /movies/{id}`
- `GET /movies/by-max-tagline` — фильм с максимальным tagline
- `GET /movies/by-directors-greater-than?director=...` — фильмы, режиссёр больше заданного
- `POST /movies/directors/humiliate` — батчево отобрать Оскары у фильмов списка режиссёров
- `GET /movies/genres` — уникальные жанры

**oscar-service** (базовый путь `/oscar`):
- `GET /oscar/operators/losers` — операторы, ни один фильм которых не получил Оскара
- `POST /oscar/directors/by-genre/{genre}/humiliate` — отобрать Оскары у фильмов режиссёров, снявших в жанре

Коды ответов: 200/201/204/400/404/405/406/415/422/500, а для oscar-service также
502/503/504 (ошибки вызова movie-service). API лабы №2 сохранено без изменений —
старые клиенты работают через gateway без адаптации.

## Структура модуля (DDD)

У обоих сервисов единый DDD-слой (пакет `ru.itmo.soa.<service>`):

```
api/          # сгенерированные из OpenAPI интерфейсы (*Api)
dto/          # сгенерированные DTO (javax Bean Validation)
controller/   # @RestController implements *Api; mapper/ (DTO↔domain)
domain/       # чистая доменная модель (immutable-классы/enum), без зависимостей
repository/
  entity/     # JPA-сущности (Hibernate 5)
  jpa/        # JpaRepository + Criteria API / HQL
  dao/        # DAO-интерфейс (только домен) + реализация
  mapper/     # MapStruct (entity↔domain)
service/      # бизнес-логика; принимает/возвращает домен, работает только через DAO
client/       # (oscar-service) Feign-клиент к movie-service
config/       # @ConfigurationProperties, конфигурация Feign, сидер данных
exception/    # глобальный @RestControllerAdvice → ApiError
```

Принципы:
- Сервис не обращается к JPA-репозиториям напрямую — только через DAO.
- DAO принимает/возвращает доменные объекты и скрывает детали БД.
- Валидация — аннотации Bean Validation в контроллере (`@Valid`/`@Validated`);
  бизнес-слой дополнительно проверяет инварианты (422).
- В `movie-service` координаты и режиссёр — отдельные таблицы, фильм ссылается
  на них через `@ManyToOne`; координаты переиспользуются по значению и ведут
  счётчик ссылок `ref_count` (при 0 — удаляются).

## Сборка и запуск

Всё управляется корневым **Makefile**:

```bash
make build    # appDist трёх Java-модулей (classpath-дистрибутивы) + сборка фронтенда (Vite)
make certs    # self-signed сертификаты: gateway.p12, gateway-truststore.p12, frontend.crt/.key
make env      # создать deploy/.env из шаблона (идемпотентно)
make up       # env + проверка certs + docker compose up -d --build
make test     # ./gradlew test (юнит-тесты)
make test-infra   # pytest-тесты против поднятого стека (tests/infra/)
make logs     # docker compose logs -f
make restart  # перезапуск контейнеров
make down     # остановить стек
make clean    # gradle clean + down (без удаления volume)
make purge    # ДЕСТРУКТИВНО: down -v (удалить volume БД) + удалить сертификаты
```

`make up` поднимает `deploy/docker-compose.yml`. PostgreSQL и Consul стартуют
первыми, затем выполняется импорт KV и запускаются приложения. Nginx и HAProxy
обнаруживают экземпляры по мере прохождения health-check. Java-образы используют JRE 11.

Точки входа после запуска:

- **frontend**: `https://localhost:8444/` (nginx проксирует `/movie-service/` и `/oscar/`
  на gateway same-origin; фронт собран с `VITE_MOVIE_API=/movie-service`, `VITE_OSCAR_API=/oscar`)
- **API через Nginx**: `https://localhost:8443/movie-service/...`, `https://localhost:8443/oscar/...`
- **Consul UI** (Services и Key/Value): `http://localhost:8500/ui/`
- **Consul DNS**: `127.0.0.1:8600` (TCP/UDP)
- **HAProxy stats**: `http://localhost:8404/stats`

Сертификаты gateway и frontend самоподписанные: в браузере нужно один раз принять
сертификат `https://localhost:8444/`.
Для Let's Encrypt: `DOMAIN=... make certs` (см. `deploy/gen-certs.sh`).

### Масштабирование Gateway

```bash
docker compose -f deploy/docker-compose.yml --env-file deploy/.env up -d --scale gateway=2
```

Каждый контейнер Gateway регистрирует в Consul свой ID и внутренний HTTPS-порт.
Nginx обнаруживает экземпляры через `_api-gateway._tcp.service.consul` и
распределяет запросы по round-robin. Выбранный адрес виден в поле `upstream`
в логах `frontend`. Чтобы вернуться к одному экземпляру, укажите `--scale gateway=1`.

## Инфраструктурные тесты (`tests/infra/`)

```bash
python3 -m pip install -r tests/infra/requirements.txt
make test-infra
```

Тесты работают с поднятым стеком: проверяют passing-регистрации, KV и его загрузку
приложениями, DNS A/SRV по TCP/UDP, маршруты Nginx/Zuul, API-контракт и HAProxy
при остановке Oscar и включении maintenance в Consul. Адреса задаются через
`CONSUL_URL`, `CONSUL_DNS_HOST`, `CONSUL_DNS_PORT`, `GATEWAY_URL`, `FRONTEND_URL`.
TLS стенда самоподписанный, тесты используют `verify=False`.

## Документация API (Swagger UI)

Интерактивная документация (из спецификаций) — в каталоге `docs/` (Swagger UI с
переключателем между сервисами). Локально:

```bash
python3 -m http.server 8080
# открыть http://localhost:8080/docs/
```

## Архитектура и документация

- [docs/architecture-hoxton.md](docs/architecture-hoxton.md) — как устроен стек:
  маршруты запросов, Consul DNS/KV/Feign, единый стек Boot 2.3, грабли Hoxton,
  развёртывание.
