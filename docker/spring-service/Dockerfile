# syntax=docker/dockerfile:1
#
# One image recipe for every Spring Boot service of this repository. It builds the service inside Docker (no local
# JDK or Maven needed, and the jars in target/ are not touched) and runs it with its logs as JSON on the console,
# where Grafana Alloy collects them automatically (monitoring/README.md, "Services in Docker").
#
# Build, from the repository root (SERVICE = the module folder):
#   docker build -f docker/spring-service/Dockerfile --build-arg SERVICE=user-service -t ecom/user-service .

# ---- 1. Build the jar -----------------------------------------------------------------------------------------------
FROM maven:3.9-eclipse-temurin-25 AS build
ARG SERVICE
WORKDIR /build
# The whole repository except what .dockerignore leaves out (.env, target/, node_modules ...): Maven needs every
# module's pom.xml, even when it builds only one service.
COPY . .
# The Maven repository is kept between builds (BuildKit cache), so dependencies are downloaded only once.
# Tests are not run here: run them with "mvn verify" before building images.
RUN --mount=type=cache,target=/root/.m2 \
    test -n "${SERVICE}" || { echo "Pass --build-arg SERVICE=<module folder>, for example user-service" >&2; exit 1; }; \
    mvn -B -q -pl "${SERVICE}" -am package -DskipTests \
    && cp "${SERVICE}"/target/"${SERVICE}"-*.jar /build/app.jar

# ---- 2. Run it ------------------------------------------------------------------------------------------------------
FROM eclipse-temurin:25-jre
WORKDIR /app
# Never run the service as root.
RUN groupadd --system app && useradd --system --gid app --no-create-home app
COPY --from=build /build/app.jar /app/app.jar
USER app

# Logging inside a container (see platform-logging, ecom-logging-defaults.yml):
#   LOG_CONSOLE_FORMAT=ecs    one JSON object per line on the console: Docker keeps it and Grafana Alloy reads it
#   LOG_FILE_ENABLED=false    no log file inside the container (Alloy cannot see it, and it would fill the disk)
#   SPRING_MAIN_BANNER_MODE   no ASCII-art banner on the console: it is not JSON
#   APP_ENVIRONMENT           the "environment" label in Grafana; override it per environment with -e / environment:
ENV LOG_CONSOLE_FORMAT=ecs \
    LOG_FILE_ENABLED=false \
    SPRING_MAIN_BANNER_MODE=off \
    APP_ENVIRONMENT=development

ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "/app/app.jar"]
