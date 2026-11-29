# SOA Lab — Movie Collection Service + Oscar Service

Два веб-сервиса (Spring Boot, DDD) по OpenAPI-спецификациям, API Gateway
(Zuul + Ribbon), масштабируемый Oscar за HAProxy и Nginx с SPA.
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
| `oscar-service` (по умолчанию ×2) | Операции с Оскарами, Feign-клиент Movie, context-path `/oscar` | 8081 внутри сети |
| `api-gateway` | Zuul Proxy, Ribbon и Consul Discovery | 8443 HTTPS внутри сети |
| `consul` | Реестр, HTTP health-check, DNS, KV и UI | 8500 HTTP, 8600 TCP/UDP |
| `log-init` | Подготовка каталогов bind-mount логов и прав HAProxy | — |
| `consul-config` | Одноразовая загрузка YAML в KV перед запуском приложений | — |
| `haproxy` | Round-robin по экземплярам Oscar из Consul DNS | 9090 внутри сети, stats 8404 |
| `frontend` | Nginx: SPA, HTTPS и балансировка экземпляров gateway | 8444 SPA, 8443 API |

```text
Клиенты → Nginx HTTPS :8444 / :8443 → Gateway (Zuul) HTTPS :8443
                                      ├─ /movie-service/** → Ribbon → Movie :8080
                                      └─ /oscar/** → HAProxy :9090 → реплики Oscar :8081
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
  каждая реплика имеет свой IP и общий внутренний порт 8081.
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
critical дольше 2 минут, удаляются из реестра. Health-check передаёт ожидаемый
ID экземпляра: другой контейнер на переиспользованном IP отвечает на такую
проверку 503, поэтому устаревшая регистрация не возвращается в балансировку.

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
все реплики получают параметры БД из окружения. Consul Config Watch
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
| `MOVIE_REPLICAS` / `OSCAR_REPLICAS` / `GATEWAY_REPLICAS` | Число контейнеров: 1 / 2 / 1 |
| `OSCAR_BACKEND_SLOTS` | Резерв DNS-слотов HAProxy, 100 |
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
make logs-files # читать файловые логи на хосте в реальном времени
make scale    # применить *_REPLICAS из deploy/.env без пересборки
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

### Изменение числа контейнеров

В Compose у `movie`, `oscar`, `gateway` используется `deploy.replicas`.
Измените `deploy/.env`:

```dotenv
MOVIE_REPLICAS=2
OSCAR_REPLICAS=4
GATEWAY_REPLICAS=2
```

Примените новые значения к работающему стеку:

```bash
make scale
```

Команда вызывает `docker compose up -d --no-deps --no-build haproxy movie oscar gateway`.
Compose создаёт или удаляет нужные контейнеры. Правка файла сама по себе не
запускает контейнеры; требуется `make scale` или `make up`. Для разового значения:

```bash
OSCAR_REPLICAS=3 make scale
# Также поддерживается GNU Make: make scale OSCAR_REPLICAS=3
```

Разовое значение действует на этот запуск команды; чтобы сохранить его,
измените `.env`. Можно также изменить `deploy.replicas` непосредственно в Compose.
Значение `0` останавливает все реплики выбранного приложения и делает его API
недоступным, пока число реплик не станет положительным.

У каждой реплики уникальный ID на основе hostname контейнера и порта. Все Oscar
слушают 8081 на разных IP; ручные `INSTANCE_ID` и отдельные сервисы `oscar-1/2`
не нужны. ID выбранного Oscar виден в `X-Instance`; ID любого Java-сервиса —
в `instance-id` ответа его `/actuator/info`.

Новые экземпляры автоматически регистрируются в Consul и начинают получать
трафик после health-check. При уменьшении числа реплик Spring снимает удаляемые
экземпляры с регистрации. DNS Nginx/HAProxy и Ribbon обновляют пул примерно
каждые 5 секунд; нужно учитывать время запуска JVM и прохождения health-check.
Перезапуск Consul, Nginx и HAProxy при изменении только числа реплик не требуется.
HAProxy включён в команду применения, чтобы изменение его ёмкости также применялось автоматически.
Graceful shutdown даёт текущим запросам до 20 секунд; Compose ждёт остановку 30 секунд.
Во время обновления DNS возможны кратковременные ошибки запросов.

HAProxy заранее резервирует `OSCAR_BACKEND_SLOTS=100` слотов для DNS-обнаружения.
Это ёмкость балансировщика, а не число запущенных Oscar. При необходимости
масштабирования выше этого значения сначала увеличьте `OSCAR_BACKEND_SLOTS` и
выполните `make up`, чтобы применить новый резерв к HAProxy. `make scale`
проверяет ёмкость до запуска, чтобы дополнительные реплики не остались без трафика.

PostgreSQL, одиночный Consul и прокси остаются по одному экземпляру: для
масштабирования БД/реестра требуется настройка кластера, а у входных прокси
публикуются фиксированные порты хоста.

## Файловые логи на хосте

Все основные контейнеры пишут логи через bind-mount в `deploy/logs/`:

| Каталог | Файлы |
|---------|-------|
| `movie/`, `oscar/`, `gateway/` | `application-<hostname>.log` и `access-<hostname>.<дата>.log` |
| `frontend/` | `frontend.log`: запуск, ошибки и access-log Nginx с адресом upstream |
| `haproxy/` | `haproxy.log`: запуск и HTTP-запросы |
| `consul/`, `postgres/`, `consul-config/` | `<имя>.log`: консольные логи соответствующего контейнера |

Просмотр в реальном времени:

```bash
make logs-files
# Или отдельно Oscar:
tail -F deploy/logs/oscar/*.log
```

У каждой Java-реплики свой файл по hostname, поэтому параллельные контейнеры
не пишут в один файл. Новые реплики создают новые файлы автоматически; чтобы
добавить их в уже запущенный `tail`, перезапустите просмотр. HTTP access-log
записывается без буферизации. Application-логи ротируются по 10 MB с историей
до 7 дней и лимитом архивов 100 MB на реплику; access-логи — ежедневно с хранением 7 дней.
Каждый входящий запрос Movie, Oscar и Gateway также создаёт INFO-запись
в основном `application-*.log` и консоли (`make logs`):

```text
HTTP method=POST path=/movie-service/movies/search status=200 duration_ms=4 instance=movie-service-<hostname>-8080
```

Запись содержит HTTP-метод, путь, итоговый статус, время обработки в миллисекундах
и фактический Consul ID. Логируются также health-check, ошибки и прямые вызовы
между сервисами (например, POST Oscar → Movie). Тело и query-параметры в этой
записи не используются. Запись появляется при завершении запроса.

Инфраструктурные файлы дописываются при перезапусках. Логи сохраняются после
`make down` и исключены из Git.

`log-init` создаёт каталоги и выдаёт HAProxy права на его каталог, сохраняя
non-root пользователя балансировщика. Консольный вывод инфраструктуры также
остаётся доступным через `make logs` / `docker compose logs`.

## ID экземпляров в HTTP-заголовках

Каждое Java-приложение добавляет свой фактический ID регистрации Consul:

| Сервис | Заголовок |
|--------|-----------|
| Movie | `X-Movie-Instance` |
| Oscar | `X-Oscar-Instance` |
| Gateway | `X-Gateway-Instance` |

Например, запрос Movie через Nginx возвращает одновременно `X-Movie-Instance`
и `X-Gateway-Instance`. ID сервиса сохраняется при проксировании через gateway.
Для совместимости Movie и Oscar также возвращают `X-Instance` с тем же ID.
Заголовки устанавливаются фильтром для успешных ответов, ошибок и Actuator;
CORS позволяет читать их из JavaScript для разрешённых origins.

```bash
curl -k -D - -o /dev/null https://localhost:8443/movie-service/movies/genres
curl -k -D - -o /dev/null https://localhost:8443/oscar/operators/losers
```

ID берётся из объекта `ConsulAutoRegistration`, а в автономном dev-режиме
используется настроенный ID с той же нормализацией, что и в Consul.

## Инфраструктурные тесты (`tests/infra/`)

```bash
python3 -m pip install -r tests/infra/requirements.txt
make test-infra
```

Тесты работают с поднятым стеком: проверяют passing-регистрации, KV и его загрузку
приложениями, DNS A/SRV по TCP/UDP, маршруты Nginx/Zuul, API-контракт и HAProxy
при остановке Oscar и включении maintenance в Consul. Отдельный тест меняет
`deploy.replicas` вверх и вниз для всех трёх приложений и проверяет, что DNS и
маршрутизация обновляются без перезапуска Consul/Nginx/HAProxy. Также проверяются
ID заголовков по реестру Consul и немедленная запись запросов в bind-mount логи. Адреса задаются через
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
