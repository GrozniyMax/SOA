# Oscar вызывает Movie через Feign и клиентскую балансировку.
FROM eclipse-temurin:11-jre

WORKDIR /app
COPY oscar-service/build/dist/lib /app/lib

# Все реплики слушают один внутренний порт на разных IP.
EXPOSE 8081
ENTRYPOINT ["java", "-cp", "/app/lib/*", "ru.itmo.soa.oscar.OscarServiceApplication"]
