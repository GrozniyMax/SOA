FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /workspace
COPY mule-esb/pom.xml ./pom.xml
COPY mule-esb/src ./src
COPY mule-esb/mule-artifact.json ./mule-artifact.json
RUN mvn -B -DskipTests package

FROM eclipse-temurin:17-jre-jammy
ARG MULE_VERSION=4.9.0
ENV MULE_HOME=/opt/mule
WORKDIR /opt
RUN apt-get update \
    && apt-get install -y --no-install-recommends ca-certificates curl unzip \
    && rm -rf /var/lib/apt/lists/* \
    && curl --fail --location --retry 3 \
       "https://repository.mulesoft.org/nexus/content/repositories/releases/org/mule/distributions/mule-standalone/${MULE_VERSION}/mule-standalone-${MULE_VERSION}.zip" \
       --output /tmp/mule.zip \
    && unzip -q /tmp/mule.zip -d /opt \
    && ln -s "/opt/mule-standalone-${MULE_VERSION}" /opt/mule \
    && rm /tmp/mule.zip
COPY --from=build /workspace/target/movie-rest-adapter-1.0.0-mule-application.jar /opt/mule/apps/movie-rest-adapter.jar
COPY deploy/start-mule.sh /usr/local/bin/start-mule.sh
RUN chmod 755 /usr/local/bin/start-mule.sh
EXPOSE 8082
ENTRYPOINT ["/usr/local/bin/start-mule.sh"]
