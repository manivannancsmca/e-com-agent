# Centralized logging: Grafana Loki, Alloy and Grafana

Every Spring Boot service writes its logs as JSON. **Grafana Alloy** collects them, **Grafana Loki** stores them and
**Grafana** shows them in one place: search, filter, follow one request through all services, find exceptions.

* Grafana: http://localhost:3000, dashboard **Microservices Logs**
* Start: `docker compose -f monitoring/docker-compose.yml up -d`
* Logs missing? Run `bash scripts/smoke-test-logging.sh` (see [Troubleshooting](#troubleshooting))

Contents: [How it works](#how-it-works) · [Start and stop](#start-and-stop) ·
[Get your service's logs into Grafana](#get-your-services-logs-into-grafana) · [Open Grafana](#open-grafana) ·
[Find logs](#find-logs) · [Labels and fields](#labels-and-fields) · [LogQL cheat sheet](#logql-cheat-sheet) ·
[What the services log](#what-the-services-log-loggingaspect) · [Settings](#settings) ·
[Add a new microservice](#add-a-new-microservice) · [Retention and limits](#retention-and-limits) ·
[Troubleshooting](#troubleshooting) · [Security: development and production](#security-development-and-production) ·
[Limits of a single Loki](#limits-of-a-single-loki) · [Files](#files)

## How it works

```mermaid
flowchart LR
    subgraph Services
        D["Service in Docker<br/>JSON on the console"]
        L["Service on this computer<br/>(IDE, mvn, java -jar)<br/>JSON file logs/*.json"]
    end
    D -- "Docker API<br/>(docker.sock)" --> A[Grafana Alloy]
    L -- "reads the file<br/>(repository mounted read-only)" --> A
    A -- "push, labels:<br/>service_name, environment, level" --> K[(Grafana Loki<br/>loki-data volume)]
    K -- LogQL --> G[Grafana<br/>dashboard + Explore]
    U((You)) -- "http://localhost:3000<br/>login" --> G
```

| Part | What it does |
|---|---|
| **platform-logging** (Maven module) | Shared by every service: JSON log format, the JSON log file, and the `LoggingAspect`, which logs calls to business methods so the business code needs no logging statements for them. The services only depend on it. |
| **Grafana Alloy** | Finds every Docker container and every `logs/*.json` file by itself, reads new lines, gives them labels and sends them to Loki. Remembers how far it has read, so restarts neither lose nor repeat lines. |
| **Grafana Loki** | Stores the lines on a Docker volume, indexed only by a few labels, and answers queries. Deletes lines older than the retention period (7 days). |
| **Grafana** | Login, the provisioned Loki data source and the **Microservices Logs** dashboard. |

The services do not know about Loki: they only write JSON to the console or to a file. The monitoring stack can be
stopped at any time and the services keep running.

Two ways to run a service, both collected automatically:

| | A. On this computer (Windows: IDE, `mvn spring-boot:run`, `java -jar`) | B. In a Docker container |
|---|---|---|
| Console | readable text, as before | JSON (`LOG_CONSOLE_FORMAT=ecs`) |
| JSON file | `logs/<service>.<date>.<n>.json` | none (`LOG_FILE_ENABLED=false`) |
| Alloy reads | the file, through the repository folder mounted into its container | the container's console, through the Docker API |

Each JSON line holds the time, level, service name and version, environment, thread, logger, message, the
correlation and trace ids, and for an exception its type, message and full stack trace:

```json
{"@timestamp":"2026-12-17T14:57:20.36Z","log":{"level":"INFO","logger":"com.ecom.user.auth.AuthService"},
 "process":{"pid":60824,"thread":{"name":"tomcat-handler-3"}},
 "service":{"name":"user-service","version":"0.1.0-SNAPSHOT","environment":"development"},
 "message":"AuthService.login ended with AuthFailedException after 71 ms: Invalid email or password.",
 "correlationId":"4f9c2a1e","traceId":"59dc20c1075e7d00d7dea9089c49a94f","spanId":"7a1f0c2b9d3e4f51","ecs":{"version":"8.11"}}
```

(one line in reality; the format is Elastic Common Schema, written by Spring Boot's structured logging)

## Start and stop

Prerequisites: Docker Desktop (or Docker Engine) with Compose v2, about 1 GB of memory and 1 GB of disk to start
with. bash and curl only for the smoke test (Git Bash on Windows).

All commands run from the repository root.

```bash
# First time only: the settings file with the Grafana password (git-ignored, never commit it)
cp monitoring/.env.example monitoring/.env
#   then set GRAFANA_ADMIN_PASSWORD in monitoring/.env to a strong password

# Start (the first start downloads the images and builds a small Loki image, about a minute)
docker compose -f monitoring/docker-compose.yml up -d
docker compose -f monitoring/docker-compose.yml ps        # wait until loki, alloy and grafana are "healthy"

# Check the whole pipeline (15 checks, about 30 seconds)
bash scripts/smoke-test-logging.sh

# Stop. The logs stay in the loki-data volume and are there again after the next start.
docker compose -f monitoring/docker-compose.yml down

# Restart everything, or one part
docker compose -f monitoring/docker-compose.yml restart
docker compose -f monitoring/docker-compose.yml restart loki

# The monitoring containers' own logs
docker compose -f monitoring/docker-compose.yml logs -f alloy

# Delete everything, including all stored logs and Grafana's users and settings
docker compose -f monitoring/docker-compose.yml down -v
```

The stack starts by itself with Docker (`restart: unless-stopped`) until you stop it with `down`. It is separate from
the application's `docker-compose.yml`, so each can be started and stopped on its own.

After changing a configuration file:

| Changed | Do |
|---|---|
| `monitoring/loki/loki-config.yml` | `docker compose -f monitoring/docker-compose.yml restart loki` |
| `monitoring/alloy/config.alloy` | `curl -X POST http://127.0.0.1:12345/-/reload` (or restart alloy) |
| `monitoring/grafana/dashboards/*.json` | nothing: Grafana reads the folder every 30 seconds |
| `monitoring/grafana/provisioning/**` | `docker compose -f monitoring/docker-compose.yml restart grafana` |
| `monitoring/.env` | `docker compose -f monitoring/docker-compose.yml up -d` (recreates what changed) |

## Get your service's logs into Grafana

Every service already depends on `platform-logging`, so there is nothing to configure. **After pulling this change,
build once (`mvn clean verify`, or `mvn install -DskipTests`) and restart running services**: a service started from
an older jar writes no JSON file.

### A. Services running on this computer (IDE or terminal, Windows)

Start the services as usual (main [README](../README.md#run-locally)):

```bash
mvn -pl order-service spring-boot:run                    # from the repository root
java -jar order-service/target/order-service-*.jar       # from the repository root
# or the Run button of your IDE
```

The console stays readable text. In addition, each service writes its logs as JSON to `logs/` in the folder it was
started from: `order-service/logs/order-service.2026-12-17.0.json` with `mvn -pl` or the IDE,
`logs/order-service.2026-12-17.0.json` with `java -jar` from the root. Alloy reads both places and finds a new file
within 5 seconds.

* The folder `logs/` is git-ignored. Other files there, such as your own `> logs/order-service.log` redirects, are
  not read and not changed.
* Started from a folder outside the repository? Alloy only sees the repository. Point the files into it with
  `LOG_DIRECTORY`, for example `LOG_DIRECTORY=D:/path/to/e-com-agent/logs` (environment variable, the root `.env`,
  or `--LOG_DIRECTORY=...` as a program argument).
* The repository is somewhere else than the folder above `monitoring/`? Set `ECOM_PROJECT_DIR` in `monitoring/.env`.

**How the files rotate.** A file grows to 20 MB, then the service continues in the next file (`.1.json`, `.2.json`
...), and each day starts again with `.0.json`. A file is never renamed: Alloy reads the files through a Windows folder
mounted into Docker, and such a folder does not always show a renamed file correctly at once (in a test Alloy then
read the old content thousands of times). So the file being written already has its final name, and Alloy simply
finds the next file. Files older than 7 days, or beyond 200 MB per service, are deleted by the service.

### B. Services running in Docker

One image recipe builds any service: [`docker/spring-service/Dockerfile`](../docker/spring-service/Dockerfile). It
sets `LOG_CONSOLE_FORMAT=ecs` (JSON console), `LOG_FILE_ENABLED=false` (no file in the container) and turns the
banner off.

```bash
# Build (from the repository root; SERVICE = the module folder)
docker build -f docker/spring-service/Dockerfile --build-arg SERVICE=user-service -t ecom/user-service .

# Run it next to the infrastructure (network of the main docker-compose.yml). Inside Docker the databases and
# brokers are reached by their service name, so override the host settings (see the service's application.yml).
docker run -d --name user-service --network ecom-agent_default --env-file .env \
  -e MYSQL_HOST=mysql -e MYSQL_PORT=3306 -p 127.0.0.1:8081:8081 ecom/user-service
```

Alloy finds a new container within 5 seconds: no configuration per service. The same with Docker Compose:

```yaml
  user-service:
    build:
      context: .
      dockerfile: docker/spring-service/Dockerfile
      args: { SERVICE: user-service }
    env_file: .env
    environment:
      MYSQL_HOST: mysql
      MYSQL_PORT: "3306"
      APP_ENVIRONMENT: development      # the "environment" label in Grafana
    labels:
      environment: development          # optional: label for containers that do not write JSON
    # logging=disabled as a label keeps a container out of Loki
```

Alloy reads the logs through the Docker API, so the containers must use Docker's default `json-file` (or `local`)
log driver. Give long-running containers log rotation (`logging: options: max-size/max-file`, as in
`monitoring/docker-compose.yml`), so their Docker logs do not fill the disk.

## Open Grafana

http://localhost:3000. User `admin` (or `GRAFANA_ADMIN_USER`), password: `GRAFANA_ADMIN_PASSWORD` in
`monitoring/.env`. Sign-up and anonymous access are off. The password from `.env` is applied only when Grafana starts
for the first time. To change it later:

```bash
docker compose -f monitoring/docker-compose.yml exec grafana grafana cli admin reset-admin-password '<new password>'
```

then put the new password into `monitoring/.env` as well (the smoke test reads it from there).

## Find logs

### The dashboard

**Microservices Logs** opens after login (also under Dashboards → Microservices). Filters at the top:

| Filter | Use |
|---|---|
| Service | one, several or all services (Spring Boot services, and also kafka, mysql ... from Docker) |
| Environment | development, test, production ... |
| Level | ERROR, WARN, INFO, DEBUG |
| Container | Docker container (empty for services running on this computer) |
| Search | text or regular expression, not case-sensitive: an order number, a correlation id, `timeout`, `ORD-\d+` |
| Time range | top right, for example "Last 15 minutes", or drag across a chart |

Panels: number of log lines, errors, warnings and services; log lines by level over time; errors and warnings by
service; then the log lines themselves: **All logs**, **Errors**, **Warnings**, **Info**, **Recent exceptions (with
stack trace)**; at the bottom one panel per selected service (open the row "Logs of each service").

The log panels show a short line: `[service] Class - message`. Click a line to see all its fields, including the
full stack trace (`error_stack_trace`).

### Errors and exceptions

* **Errors** panel: every ERROR line. Set Service to narrow it down.
* **Recent exceptions** panel: every line with a stack trace, whatever its level. The stack trace is logged once,
  by the code that handled the error (for REST calls the `GlobalExceptionHandler`), so each error appears once.
* **Follow one request**: copy its `correlationId` (in the error response or in any line) into Search: you see that
  request's lines in every service, in order. In a line's details, the correlationId link does the same.
* **Slow calls**: search `slower than` (WARN lines of the LoggingAspect).

### Explore (your own queries)

Grafana → Explore → data source **Loki**. Pick labels with the "Label browser" or type LogQL (below). Explore's
"Live" button follows new lines as they arrive.

## Labels and fields

Loki indexes only **labels**. Keep them few and stable: each new label value creates a new stream, and values that
change all the time (request id, user id, order id) would slow Loki down. Such values stay inside the line.

| Label | Values | Comes from |
|---|---|---|
| `service_name` | `order-service`, `user-service`, `kafka`, `mysql` ... | `spring.application.name` (JSON `service.name`); for other containers the Compose service or container name |
| `environment` | `development`, `test`, `production` ... | `APP_ENVIRONMENT` of the service; otherwise the container label `environment`, otherwise `LOG_ENVIRONMENT` of Alloy |
| `level` | `ERROR`, `WARN`, `INFO`, `DEBUG`, `TRACE` | JSON `log.level`; for plain-text lines the first level word in the line |
| `container` | `ecom-agent-kafka-1`, `user-service` ... | Docker only |
| `source` | `docker`, `local-file` | how Alloy read the line |

**Structured metadata**: stored next to each line, searchable, but not indexed: `correlation_id`, `trace_id`, and for
files `filename`. Loki adds `detected_level`.

**JSON fields** of the services' lines. After `| json` in LogQL they are available with `_` instead of `.`:

| Field | After `\| json` | Example |
|---|---|---|
| `@timestamp` | (the line's time) | `2026-12-17T14:57:20.36Z` |
| `log.level`, `log.logger` | `log_level`, `log_logger` | `ERROR`, `com.ecom.order.OrderService` |
| `message` | `message` | `Order ORD-12 placed` |
| `service.name`, `service.version`, `service.environment` | `service_name`, `service_version`, `service_environment` | `order-service` |
| `process.pid`, `process.thread.name` | `process_pid`, `process_thread_name` | `tomcat-handler-3` |
| `error.type`, `error.message`, `error.stack_trace` | `error_type`, `error_message`, `error_stack_trace` | `java.sql.SQLTransientConnectionException` |
| `correlationId`, `traceId`, `spanId` | `correlationId`, `traceId`, `spanId` | `4f9c2a1e` |

## LogQL cheat sheet

A query starts with labels in `{}` (at least one), then filters with `|`. Reference:
https://grafana.com/docs/loki/latest/query/

```logql
{service_name="order-service"}                                   # all lines of one service
{service_name="order-service", level="ERROR"}                    # its errors
{level=~"ERROR|WARN"}                                            # errors and warnings of all services
{service_name=~"order-service|user-service", environment="development"}

{service_name=~".+"} |= "ORD-1234"                               # lines containing a text (all services)
{service_name=~".+"} |~ "(?i)timeout|refused"                    # regular expression, not case-sensitive
{service_name="order-service"} != "actuator"                     # lines NOT containing a text
{service_name=~".+"} | correlation_id="4f9c2a1e"                 # one request, through all services

{service_name="order-service"} | json | error_type=~".*SQLException"   # by a JSON field
{service_name="order-service"} | json | log_logger=~"com.ecom.order.payment.*"
{service_name=~".+"} |= "slower than"                            # slow business methods (LoggingAspect)

{service_name="order-service"} | json | line_format "{{.log_level}} {{.message}}"   # shorter lines

sum by (service_name) (count_over_time({level="ERROR"}[5m]))     # errors per service, per 5 minutes
topk(5, sum by (service_name) (rate({service_name=~".+"}[5m])))  # the 5 services that log most
```

## What the services log (LoggingAspect)

The business code keeps its own logging statements where they explain something. In addition, the `LoggingAspect`
(Spring AOP, in `platform-logging`) logs calls to business methods **without any code in the services**: every public
method of the `@Service` and `@RestController` classes in the `com.ecom` packages.

| Situation | Level | Example |
|---|---|---|
| call starts | DEBUG | `OrderService.placeOrder started` |
| call ends | DEBUG | `OrderService.placeOrder completed in 42 ms` |
| call ends, but slowly (over 2 s) | WARN | `OrderService.placeOrder completed in 3120 ms, slower than 2000 ms` |
| expected exception (not found, conflict, invalid input, not allowed ...) | INFO | `OrderService.getOrder ended with NotFoundException after 3 ms: Order ORD-9 was not found` |
| any other exception | WARN | `OrderService.placeOrder failed with IllegalStateException after 12 ms: ...` |

* DEBUG is off by default, except in order-service and inventory-service: their application.yml sets
  `com.ecom.order` and `com.ecom.inventory` to DEBUG, so order and product activity shows in Grafana. To change
  the level of one service or package: `logging.level.com.ecom.policy=DEBUG` (application.yml, environment variable
  `LOGGING_LEVEL_COM_ECOM_POLICY=DEBUG`, or `--logging.level.com.ecom.policy=DEBUG`). In production, turn the two
  down with `LOGGING_LEVEL_COM_ECOM_ORDER=INFO` and `LOGGING_LEVEL_COM_ECOM_INVENTORY=INFO`.
* An exception is logged once, in one line without a stack trace, at the method where it appeared. The stack trace
  is logged by the code that handles the exception. The exception itself is passed on unchanged: the aspect never
  changes what a method does.
* **Argument values and return values are never logged**: they can contain passwords, tokens or personal data. The
  exception message is logged, so never put secrets or personal data into exception messages.
* The gateway is reactive and has no `@Service` or `@RestController` classes, so the aspect logs nothing there; its
  logs are JSON like the others.

Settings (defaults in `platform-logging/src/main/resources/ecom-logging-defaults.yml`):

| Property | Default | Meaning |
|---|---|---|
| `ecom.logging.aspect.enabled` | `true` | `false` switches the aspect off |
| `ecom.logging.aspect.slow-call-threshold` | `2s` | slower calls are logged as WARN (agent-service: `2m`, a chat answer takes that long on a CPU) |
| `ecom.logging.aspect.expected-exceptions` | the project's 4xx exceptions | logged at INFO instead of WARN; subclasses count; a class a service does not have is skipped |

A list in a service's `application.yml` **replaces** the default list (Spring Boot does not merge lists). To add an
expected exception, add it to the shared list in `ecom-logging-defaults.yml`.

## Settings

All logging settings live in one file, `platform-logging/src/main/resources/ecom-logging-defaults.yml`, with the
lowest priority: a service's `application.yml`, the root `.env`, environment variables and command-line arguments
override them. The Logback configuration that uses them is `ecom-logback-spring.xml` next to it.

| Environment variable | Default | Meaning |
|---|---|---|
| `LOG_CONSOLE_FORMAT` | empty: readable text | `ecs`: one JSON object per line on the console (set by the Docker image) |
| `LOG_FILE_ENABLED` | `true` | `false`: no JSON file (set by the Docker image) |
| `LOG_DIRECTORY` | `logs` | folder of the JSON files, relative to the folder the service was started from |
| `APP_ENVIRONMENT` | `development` | the `environment` label of the service's lines |
| `LOGGING_LEVEL_<PACKAGE>` | `INFO` | log level of a package, for example `LOGGING_LEVEL_COM_ECOM_ORDER=DEBUG` |

| Property | Default | Meaning |
|---|---|---|
| `ecom.logging.file.max-file-size` | `20MB` | then the service continues in the next file |
| `ecom.logging.file.max-history` | `7` | days of files kept |
| `ecom.logging.file.total-size-cap` | `200MB` | the most all files of one service may use |

Monitoring stack (`monitoring/.env`): `GRAFANA_ADMIN_USER`, `GRAFANA_ADMIN_PASSWORD`, `LOKI_RETENTION_PERIOD`,
`LOG_ENVIRONMENT` (environment label of lines that carry none, such as Kafka's), the ports `GRAFANA_PORT`,
`LOKI_PORT`, `ALLOY_PORT`, and `ECOM_PROJECT_DIR`. See [`.env.example`](.env.example).

The tests write their JSON files to `target/test-logs/` (root `pom.xml`), so test logs never reach Loki.

## Add a new microservice

1. Add the dependency, first in the service's `<dependencies>`:
   ```xml
   <!-- Shared logging settings and LoggingAspect: JSON logs for Grafana Loki (monitoring/README.md) -->
   <dependency>
       <groupId>com.ecom</groupId>
       <artifactId>platform-logging</artifactId>
   </dependency>
   ```
2. Give it a `spring.application.name` in `application.yml`: that is its `service_name` in Grafana.
3. Do not copy logging settings into the service, and do not add a `logback.xml` or `logback-spring.xml`: the shared
   settings would no longer apply.
4. Start it. Its logs appear within seconds, and the dashboard's Service filter lists it by itself.

Its own expected exceptions (answers such as "not found", not faults) go into the shared list, see above.

## Retention and limits

* **Retention**: 7 days. Change `LOKI_RETENTION_PERIOD` in `monitoring/.env` (`72h`, `336h`, `720h` ...), then
  `docker compose -f monitoring/docker-compose.yml up -d`. Loki's compactor deletes older lines (it runs every 10
  minutes; deleted data is really gone 2 hours later).
* **Restarts**: the logs, the index and the write-ahead log are on the `loki-data` volume, so they survive restarts
  of Loki, of Docker and of the computer, and `down` (not `down -v`). Alloy remembers its read positions in the
  `alloy-data` volume.
* **Ingestion limits** (`monitoring/loki/loki-config.yml`, `limits_config`): 16 MB/s (bursts of 32 MB), 8 MB/s per
  stream, lines over 256 KB are shortened, at most 5000 streams and 15 labels, lines older than 7 days are refused.
  A burst above the limits is refused by Loki and retried by Alloy.
* **Disk**: Loki needs about as much disk as the logs of the retention period, compressed (often a tenth of the raw
  size). Check with `docker system df -v | grep loki-data`.

## Troubleshooting

**First run the smoke test**: `bash scripts/smoke-test-logging.sh`. It checks Loki, Alloy and Grafana, writes a test
line through a file and through a new container, waits for both in Loki, and lists the services that logged in the
last 15 minutes. Every FAIL line says what is wrong.

| Symptom | Check |
|---|---|
| Nothing at all in Grafana | `docker compose -f monitoring/docker-compose.yml ps`: all three "healthy"? Time range at the top right? |
| A service on this computer is missing | Is it writing `logs/<service>.<date>.<n>.json`? If not: rebuild and restart it (it needs `platform-logging`), and check `LOG_FILE_ENABLED`. Is the file inside the repository (see `LOG_DIRECTORY`)? |
| A container is missing | `docker logs <container>` shows lines? Label `logging=disabled`? Containers of Testcontainers and of the monitoring stack are skipped on purpose. |
| Which files and containers Alloy reads | Alloy's page http://localhost:12345: `loki.source.file` and `loki.source.docker` list their targets; a red component shows its error; "Live debugging" on `loki.process.services` shows lines as they pass |
| Alloy's or Loki's own errors | `docker compose -f monitoring/docker-compose.yml logs --since 10m alloy` (or `loki`) |
| Old lines are missing | Lines older than 7 days are refused, and deleted after the retention period |
| A line has no level | A plain-text line without a level word (for example from a database container) |
| Grafana password lost | `reset-admin-password`, see [Open Grafana](#open-grafana) |

Loki directly (this computer only): `curl http://127.0.0.1:3100/ready`, and the label values it knows:
`curl -s http://127.0.0.1:3100/loki/api/v1/label/service_name/values`.

## Security: development and production

| Topic | Development (this setup) | Production |
|---|---|---|
| **Loki** | No login (`auth_enabled: false`). Port bound to `127.0.0.1`: not reachable from the network, never from the internet. | Never publish Loki. Private network only; put an authenticating gateway in front (or Grafana Cloud), enable `auth_enabled: true` (tenants) and TLS. |
| **Grafana** | Login required, sign-up and anonymous access off, port bound to `127.0.0.1`. Admin password in the git-ignored `monitoring/.env`. | TLS through a reverse proxy, single sign-on (OAuth, LDAP), personal accounts with the Viewer role, admin password from a secrets manager (`GF_SECURITY_ADMIN_PASSWORD__FILE`). |
| **Docker socket** | Mounted only into Alloy. `:ro` protects the file, not the API: whoever can use the socket controls Docker. Alloy only lists containers and reads their logs. | Give Alloy a socket proxy that allows only those read calls (for example `docker-socket-proxy` with `CONTAINERS=1`, everything else off). On Kubernetes, Alloy reads the pod log files instead and needs no socket. |
| **Alloy page** (`:12345`) | No login, bound to `127.0.0.1`. | Do not publish it. |
| **Alloy to Loki** | Plain HTTP inside the `ecom-monitoring` network. | TLS and authentication (`basic_auth` or a tenant header) when the traffic leaves one machine. |
| **Secrets** | `monitoring/.env` and `.env` are git-ignored; the `.env.example` files hold placeholders. | A secrets manager, Docker or Kubernetes secrets; never in images or in Git. |
| **Log content** | The LoggingAspect never logs arguments or return values; requests with passwords were tested: no password in any line. | The same rules, plus reviews: no passwords, tokens, API keys, database credentials or personal data in log statements or exception messages. Retention as required by your data-protection rules. |

## Limits of a single Loki

This setup runs Loki as **one process with its data on one local volume** ("monolithic" mode). That is right for
development and small installations, but:

* **No redundancy.** While Loki is down, nothing can be searched. Alloy retries for a few minutes (verified with a
  restart of the whole stack: no line lost, none doubled); after a longer outage new lines can be lost.
* **One disk.** A lost or full volume means lost logs. Back up the `loki-data` volume if the logs matter.
* **One machine.** Writes and queries share its CPU, memory and disk: suitable for a few GB of logs per day.
* **No access control per team** (`auth_enabled: false`, one tenant).

For production, run Loki in *simple scalable* or *microservices* mode (official Helm chart) with object storage
(S3, GCS, Azure Blob or MinIO), replication factor 3 and caches, or use a managed service such as Grafana Cloud. The
services and Alloy stay the same: only the `loki.write` URL and its authentication change.

## Files

| File | What it is |
|---|---|
| `monitoring/docker-compose.yml` | Loki, Alloy and Grafana: volumes, health checks, restart policy, own network |
| `monitoring/.env.example` | settings of the stack; copy to `monitoring/.env` (git-ignored) |
| `monitoring/loki/loki-config.yml` | Loki: local storage, retention, ingestion limits |
| `monitoring/alloy/config.alloy` | Alloy: Docker discovery, local files, JSON parsing, labels |
| `monitoring/grafana/provisioning/datasources/loki-datasource.yml` | the Loki data source, created at every start |
| `monitoring/grafana/provisioning/dashboards/dashboard-provider.yml` | loads the dashboards folder |
| `monitoring/grafana/dashboards/microservices-logs.json` | the Microservices Logs dashboard |
| `platform-logging/` | shared logging module: `ecom-logging-defaults.yml`, `ecom-logback-spring.xml`, `LoggingAspect` |
| `docker/spring-service/Dockerfile` | image recipe for any service, JSON logs on the console |
| `scripts/smoke-test-logging.sh` | end-to-end check of the pipeline |
