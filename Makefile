COMPOSE = docker compose -f deploy/docker-compose.yml --env-file deploy/.env
CERTS_DIR = deploy/certs
GRADLE = ./gradlew
# Фронт ходит на API same-origin через nginx-проксирование — пути относительные.
VITE_ENV = VITE_MOVIE_API=/movie-service VITE_OSCAR_API=/oscar

.PHONY: all build certs env up down restart logs logs-files ps test test-python test-integration scale check-replicas config-sync clean purge

all: build up

## build: jar-ы трёх Java-модулей (appDist привязан к assemble) + фронтенд (Vite)
build:
	$(GRADLE) :movie-service:assemble :oscar-service:assemble :api-gateway:assemble
	$(VITE_ENV) npm --prefix frontend run build

## certs: генерация self-signed сертификатов для gateway и nginx
certs:
	bash deploy/gen-certs.sh

## env: создать deploy/.env из шаблона, если ещё нет (идемпотентно)
env:
	@test -f deploy/.env || cp deploy/.env.example deploy/.env

## up: поднять стек (env + сертификаты обязательны, jar-ы должны быть собраны)
up: check-replicas
	@if [ ! -f $(CERTS_DIR)/gateway.p12 ]; then \
		echo "Нет $(CERTS_DIR)/gateway.p12 — сначала выполните: make certs"; \
		exit 1; \
	fi
	$(COMPOSE) up -d --build --remove-orphans

## check-replicas: проверить ёмкость HAProxy до изменения числа контейнеров
check-replicas: env
	$(COMPOSE) config --format json | python3 deploy/check-replicas.py

## scale: применить *_REPLICAS из deploy/.env без пересборки и перезапуска прокси
scale: check-replicas
	$(COMPOSE) up -d --no-deps --no-build haproxy movie mule oscar gateway

## config-sync: обновить Consul KV из deploy/consul/config/*.yml
config-sync: env
	$(COMPOSE) run --rm consul-config

down:
	$(COMPOSE) down

restart:
	$(COMPOSE) restart

logs:
	$(COMPOSE) logs -f --tail=100

## logs-files: следить за bind-mount логами на хосте
logs-files:
	tail -n 100 -F deploy/logs/*/*.log

ps:
	$(COMPOSE) ps

test: test-python
	$(GRADLE) test

test-python:
	python3 -m unittest discover -s tests/lab4 -v

test-integration:
	@test -n "$(LAB4_BASE_URL)" || (echo "Set LAB4_BASE_URL to a running Compose API" && exit 1)
	LAB4_BASE_URL="$(LAB4_BASE_URL)" python3 -m unittest discover -s tests/lab4 -p 'test_movie_rest_adapter.py' -v

## clean: без удаления volume БД; для полного сброса есть purge
clean:
	$(GRADLE) clean
	$(COMPOSE) down

## purge: ДЕСТРУКТИВНО — останавливает стек, удаляет volume БД и сертификаты
purge:
	$(COMPOSE) down -v
	rm -rf $(CERTS_DIR)
