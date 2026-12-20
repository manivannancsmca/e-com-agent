# 14. Kubernetes deployment of the AI platform (Kind now, AWS later)

How the platform runs on Kubernetes: the AI parts (Spring AI chat, RAG, Ollama, Qdrant), the business services, the
data stores, autoscaling with HPA and KEDA, monitoring, two local clusters, and the road to AWS. It answers the
"Additional Development Requirements – Spring AI + RAG + Qdrant + Ollama + Kubernetes Deployment" (sections 21–37)
and lists what in that requirement did not match this project, with what was done instead.

How to run it, test it and fix problems: [kubernetes/README.md](../kubernetes/README.md).

## Contents

* [Corrections to the requirement](#corrections-to-the-requirement)
* [Architecture](#architecture)
* [Components and decisions](#components-and-decisions)
* [Two local clusters](#two-local-clusters)
* [Autoscaling: HPA and KEDA](#autoscaling-hpa-and-keda)
* [Resources and sizing](#resources-and-sizing)
* [Security](#security)
* [Monitoring](#monitoring)
* [Changing a model](#changing-a-model)
* [Phase 6: asynchronous policy ingestion](#phase-6-asynchronous-policy-ingestion)
* [AWS migration](#aws-migration)
* [Phases](#phases)
* [Deliverables](#deliverables)
* [Versions](#versions)

## Corrections to the requirement

The requirement was written partly for a generic platform. Where it did not match this repository, or would not
work as written, the implementation follows the project; each point says why.

| # | The requirement says | What is true / what is better | What was done |
|---|---|---|---|
| 1 | Builds on an existing Kubernetes/Kind setup (sections 1–20) | The repository had no Kubernetes files at all, only Docker Compose | The base platform was created too: Kind clusters, namespaces, all seven services, MySQL, PostgreSQL, Redis, Kafka |
| 2 | Create a new `spring-ai-service` | It exists already: **agent-service** is the Spring AI service (ChatClient, Ollama, tools, MCP client, guards, prompt-injection protection, token tracking, budgets and rate limits, flow control, circuit breaker, OpenAI-compatible provider switch). A second one would duplicate all of it | `spring-ai-service` = agent-service; `rag-service` = **policy-service** (upload, chunking, embeddings, hybrid search, versions, Qdrant copy). Nothing new was coded |
| 3 | Document metadata and the master copy in MySQL | Policies live in **PostgreSQL `policy_db`** with pgvector, which is also the primary search. Qdrant holds a copy kept in step by `QdrantAutoSync` ([docs/12](12-qdrant.md)) | Kept as is. Moving the search itself to Qdrant is a separate, measured change (retrieval evaluation first) |
| 4 | Filter by `companyId` / `projectId` (multi-tenant) | The platform is a single shop: there is no tenant in any table, token or event. Access is decided by role (customer, supervisor, admin), document status (only `ACTIVE` and effective documents are searchable) and category | No tenant fields invented. If tenants come, they need a design across every service, not only in Qdrant payloads |
| 5 | Kafka event example `document-uploaded` with its own fields | Every event here uses `EventEnvelope` (eventId, PascalCase eventType, eventVersion, aggregateId, correlationId, occurredAt, payload), dotted topic names, the transactional outbox, `processed_events` for duplicates and `.DLT` dead-letter topics ([docs/04](04-kafka-events.md)) | Phase 6 design uses topic `policy.document.uploaded`, eventType `PolicyDocumentUploaded`, the same envelope and rules ([below](#phase-6-asynchronous-policy-ingestion)) |
| 6 | A separate `rag-ingestion-service` codebase | Ingestion writes `policy_db`. A second codebase writing the same database breaks "one database per service" and duplicates the chunking/embedding code | **policy-ingestion-worker** = the policy-service image started with an extra Spring profile: same code, same database owner, scaled separately. Manifests prepared; the code is Phase 6 |
| 7 | Ingestion is already asynchronous through Kafka | Today an upload is **synchronous** (the admin waits until the chunks are embedded), and policy-service does not use Kafka yet. The original file is not kept, only its name, SHA-256 and the chunks | Kafka ingestion is designed as Phase 6 (code change). Keeping original files needs object storage (MinIO locally, S3 on AWS) |
| 8 | KEDA `maxReplicaCount: 5` | The topics have 3 partitions (at most 3 consumers do work), and every worker calls the **same single Ollama**, which embeds on CPU. Five workers would mostly wait | `maxReplicaCount: 2`, `lagThreshold: "2"`, scale to 0 when idle. `bootstrapServers` must be the in-cluster name `kafka.ecom-data.svc.cluster.local:9092`, not `localhost` |
| 9 | HPA on CPU **and memory** for the AI REST service | A JVM keeps its heap after load, so memory-based scaling adds pods that never go away. More chat pods do not make the single model server faster | HPA on CPU only, min 1 max 2, slow scale-down (5 min). The real limit is model capacity, handled by the agent's flow control (`AGENT_MODEL_MAX_*`) |
| 10 | Prometheus scrapes Ollama `/metrics` | Ollama has **no Prometheus endpoint** | Ollama is observed from the callers (Spring AI `gen_ai_client_*` metrics, agent queue metrics) and from the container (cAdvisor CPU/memory, probe results). On a GPU: NVIDIA DCGM exporter |
| 11 | Separate `pvc.yaml` files for Ollama and Qdrant | A StatefulSet makes its own PVC from `volumeClaimTemplates`; a separate PVC file would be a second, unused volume | `volumeClaimTemplates` only: `models-ollama-0` (20 Gi), `data-qdrant-0` (5 Gi) |
| 12 | `secret.yaml` files in the repository | Committed Secrets are only base64, i.e. readable by anyone with the repository | Secrets are made from the developer's `.env` by `deploy.ps1`, one per service with only the keys it needs. On AWS: Secrets Manager + External Secrets Operator |
| 13 | ingress-nginx for HTTP access | The ingress-nginx project was retired in March 2026 (no more releases or security fixes) | Locally the gateway is a NodePort published on `localhost` by Kind. On AWS: AWS Load Balancer Controller (ALB) or the Gateway API |
| 14 | Example models `llama3`, `mxbai-embed-large` … | The project uses `qwen3.5:4b` (chat, tool calling) and `nomic-embed-text:v1.5` (768 dimensions; the database column is `vector(768)`) | Same models in Kubernetes. Changing the **embedding** model means a migration and re-embedding everything ([Changing a model](#changing-a-model)); other chat models only after evaluation |
| 15 | Two clusters share one Qdrant collection (option A) | Each cluster's policy-service runs `QdrantAutoSync`, which **deletes** points its own database does not know: two clusters on one collection would delete each other's points. A shared Ollama/Qdrant is also a single point of failure for both | Shared Ollama and Qdrant (cluster 1), but cluster 2 uses its own collection `policy_chunks_ecom_2`. Business data is never shared between clusters |
| 16 | Short service names across namespaces (`http://ollama:11434`) | A short name only resolves inside the same namespace | Full names everywhere: `ollama.ecom-ai.svc.cluster.local` |
| 17 | Latest Kind (Kubernetes 1.37) | KEDA 2.21 supports Kubernetes 1.34–1.36 | Kind node image pinned to Kubernetes 1.36.4 (with its digest) |
| 18 | KEDA for the AI REST service too | agent-service answers HTTP; its Kafka listeners are small and not the load. KEDA scales on events, HPA on request load | agent-service: HPA only. KEDA only for the ingestion worker (one autoscaler per Deployment, never both) |
| 19 | "Runs on any laptop" | The full cluster 1 requests about 14.5 GB of memory (Ollama alone 6 GiB) | Documented: Docker Desktop needs 16 GB for cluster 1, 24 GB for both clusters |

One more point found on the way, not changed: `docker-compose.yml` does not set `KAFKA_LOG_DIRS`, so the Compose Kafka
may not write to its `kafka-data` volume (the image's default directory is elsewhere). The Kubernetes Kafka sets it
explicitly. Worth checking separately.

## Architecture

```mermaid
flowchart LR
    user([Browser / API client]) -->|localhost:18080| gw

    subgraph c1["Kind cluster ecom-1"]
        subgraph ns1["namespace ecom"]
            gw[api-gateway] --> us[user-service]
            gw --> os[order-service]
            gw --> is[inventory-service<br/>MCP server]
            gw --> ps[policy-service<br/>RAG]
            gw --> as[agent-service<br/>Spring AI · HPA 1-2]
            gw --> ns[notification-service]
            as -->|tools| os & is & ps
            w[policy-ingestion-worker<br/>KEDA 0-2 · Phase 6]:::future
        end
        subgraph ai1["namespace ecom-ai"]
            ol[(Ollama<br/>qwen3.5:4b · nomic-embed-text<br/>PVC 20Gi)]
            qd[(Qdrant<br/>PVC 5Gi)]
        end
        subgraph data1["namespace ecom-data"]
            my[(MySQL)]
            pg[(PostgreSQL<br/>pgvector · policy_db)]
            rd[(Redis)]
            kf[(Kafka)]
        end
        subgraph mon1["namespace monitoring"]
            pr[Prometheus] --- gf[Grafana]
            ke[Kafka exporter]
        end
        as -->|chat| ol
        ps -->|embeddings| ol
        ps -->|copy of chunks| qd
        ps --> pg
        w -.-> ol & pg & kf
        kf -.->|lag| keda[KEDA]
        keda -.->|scales| w
    end

    subgraph c2["Kind cluster ecom-2 (same, without Ollama, Qdrant, Grafana)"]
        gw2[api-gateway + 6 services] --> data2[(own MySQL, PostgreSQL,<br/>Redis, Kafka)]
        pr2[Prometheus]
    end
    gw2 -->|ecom-1-control-plane:31434| ol
    gw2 -->|":31634 · collection policy_chunks_ecom_2"| qd
    gf -->|ecom-2-control-plane:30090| pr2

    classDef future stroke-dasharray: 5 5
```

What talks to what:

* **Chat**: browser → api-gateway (JWT check, rate limit) → agent-service → Ollama (`qwen3.5:4b`). Tools call
  order, inventory (MCP) and policy-service with the customer's own token.
* **RAG search**: policy-service embeds the question with Ollama (`nomic-embed-text:v1.5`), searches pgvector and
  full text in PostgreSQL, and returns passages with their sources. Qdrant holds a synced copy.
* **Upload** (today): admin → gateway → policy-service, which chunks, embeds and stores before answering.
  Phase 6 moves the embedding to the worker through Kafka.
* **Events**: the services exchange Kafka events through the transactional outbox, as with Docker Compose.

## Components and decisions

### Ollama (`kubernetes/infrastructure/ollama`)

* **StatefulSet, 1 replica, never autoscaled.** A model server is limited by CPU/GPU and memory, not by request
  count. A second replica would need another 6–8 GB, load the models again, and split a queue that the agent already
  manages. Throughput grows with a GPU or a faster model server (vLLM), not with copies on the same machine.
* **Models on a persistent volume** (`/root/.ollama`, 20 Gi): a pod restart does not download 4 GB again.
* **Models are pulled by a Job** (`ollama-model-pull`), listed in the ConfigMap (`MODELS_TO_PULL`), so the model
  list is configuration, not a hand-typed command. The Job is idempotent: a model already present is only checked.
* **Server settings** in the ConfigMap: `OLLAMA_NUM_PARALLEL=1` (CPU answers one request at a time anyway),
  `OLLAMA_MAX_LOADED_MODELS=2` (chat + embedding stay loaded), `OLLAMA_KEEP_ALIVE=24h` (no reload after a quiet
  hour), `OLLAMA_MAX_QUEUE=16`, `OLLAMA_NO_CLOUD=true` (only local models).
* **Waiting for the model**: agent-service and policy-service have an init container that asks Ollama for their model
  (`/api/show`) before the application starts, at most 15 minutes. They start anyway afterwards and report the
  problem through their health and logs, instead of hanging.
* **CPU or GPU**: the manifests are for CPU. For an NVIDIA GPU: install the NVIDIA device plugin (on Kind this needs
  extra setup with the NVIDIA container toolkit; on EKS a GPU node group), uncomment the `nvidia.com/gpu: 1` limit in
  the StatefulSet, add a node selector/toleration for the GPU nodes, and raise `OLLAMA_NUM_PARALLEL`. For production
  throughput the project's recommendation is vLLM on a GPU ([docs/11](11-model-serving-and-load-tests.md)); the agent
  switches with `AGENT_CHAT_PROVIDER=openai`.

### Qdrant (`kubernetes/infrastructure/qdrant`)

* **StatefulSet, 1 replica, never autoscaled.** A single Qdrant node is not a cluster: a second replica would be a
  second, empty database. Scaling Qdrant means its distributed mode (shards, replication factor) or a managed Qdrant
  Cloud cluster, planned when data or traffic needs it.
* **Unprivileged image** (`v1.20.4-unprivileged`, user 1000, no root), storage and snapshots on one volume.
* **Two API keys** from the Secret `qdrant-secrets`: the full key for policy-service, a read-only key for
  Prometheus. Health endpoints (`/readyz`, `/livez`) need no key, so probes work without it.
* **Not the master copy.** Qdrant can always be rebuilt from PostgreSQL by the sync, so its backup is optional and the
  documents are never stored only in Qdrant.

### agent-service: the Spring AI service (`kubernetes/microservices/agent-service`)

* Stateless (conversation memory in Redis, data in MySQL), so it can have more than one pod: HPA on CPU, 1–2 pods.
* Model settings are in its ConfigMap (`AGENT_CHAT_PROVIDER`, `AGENT_CHAT_MODEL`, `AGENT_MODEL_MAX_CONCURRENT`,
  `AGENT_MODEL_MAX_WAITING`, `AGENT_MODEL_MAX_WAIT`, `AGENT_OLLAMA_KEEP_ALIVE`); keys in its Secret.
* Graceful shutdown: 150 s grace period, Spring waits up to 120 s for running answers, `preStop` sleep 5 s so the
  Service stops sending traffic first.

### policy-service: the RAG service (`kubernetes/microservices/policy-service`)

* 1 replica: `QdrantAutoSync` and the upload path assume one writer. More replicas are possible for search only,
  after the sync runs in one place (a leader or the worker).
* `SPRING_AI_OLLAMA_EMBEDDING_MODEL` and `POLICY_QDRANT_COLLECTION` in its ConfigMap, `QDRANT_API_KEY` in its Secret.

### The other services, data stores and monitoring

* user, order, inventory, notification services and the gateway: one Deployment and Service each, probes on
  `/actuator/health/*`, metrics on `/actuator/prometheus`. user-service uses the `Recreate` strategy and exactly one
  pod: without `JWT_PRIVATE_KEY_LOCATION` it makes a new signing key at every start, so two pods would issue tokens
  the other cannot verify (on AWS: a shared key from Secrets Manager, then more pods are fine).
* MySQL 8.4, PostgreSQL 17 + pgvector, Redis 7.4, Kafka 4.4 (KRaft, no ZooKeeper): StatefulSets with one PVC each,
  initialised by the same scripts as Docker Compose (`docker/mysql/init`, `docker/postgres/init`, loaded into
  ConfigMaps by `deploy.ps1`). Topic auto-creation is off, as in Compose: the services create their topics.
* Prometheus, Grafana, Kafka exporter: [Monitoring](#monitoring).

### Configuration in one place

| Kind of setting | Where |
|---|---|
| Addresses of databases, Kafka, Redis, the other services | ConfigMap `platform-config` ([microservices/common](../kubernetes/microservices/common/configmap.yaml)) |
| Ollama and Qdrant addresses | ConfigMap `ai-endpoints` (same file; cluster 2 overrides it) |
| Models, model capacity, collection names | ConfigMaps of agent-service, policy-service, Ollama |
| Passwords, API keys, client secrets | Secrets made from `.env` by [deploy.ps1](../kubernetes/scripts/deploy.ps1) |
| Per-cluster differences (NodePorts, cluster-2 addresses, collection name) | `kubernetes/overlays/local-cluster-N` |

## Two local clusters

The requirement asks for two Kind clusters sharing the AI infrastructure. Two options were compared:

| | A: shared Ollama + Qdrant in cluster 1 (built) | B: Ollama + Qdrant in each cluster |
|---|---|---|
| Memory | one Ollama (6–8 GB) for both | two Ollamas: about 8 GB more |
| Model downloads | once | twice |
| Independence | cluster 2 depends on cluster 1 (single point of failure) | fully independent |
| Closest to | a central AI platform team serving several environments | separate environments, e.g. dev and staging |

Option A is built, because memory is the limit on a laptop. To make it work safely:

* Cluster 1 gives Ollama and Qdrant **NodePorts that are not published to Windows**: reachable from the other Kind
  node on the Docker network `kind`, not from the browser or the local network.
* Their NetworkPolicies allow, besides the `ecom` namespace, only the Docker network range (`172.16.0.0/12`), and
  `externalTrafficPolicy: Local` keeps the caller's address so that rule can work.
* Cluster 2 uses **its own Qdrant collection** (`policy_chunks_ecom_2`): see correction 15.
* The clusters share **no business data**: each has its own databases and Kafka. Grafana in cluster 1 reads both
  Prometheus servers.

Option B needs no code change: deploy the `ollama` and `qdrant` folders in cluster 2's infrastructure overlay and
drop its `shared-ai.yaml` patch.

## Autoscaling: HPA and KEDA

| | agent-service | policy-ingestion-worker (Phase 6) | Ollama, Qdrant, databases, Kafka |
|---|---|---|---|
| Autoscaler | HPA (metrics-server) | KEDA ScaledObject (Kafka lag) | none: one replica, scaled by giving it more resources |
| Signal | CPU above 70% of the request | unread messages of group `policy-ingestion-worker` on `policy.document.uploaded` | |
| Replicas | 1 – 2 | 0 – 2 | 1 |
| Up | after 60 s, one pod per 2 min | when lag > 0 (activation), one pod per 2 unread documents | |
| Down | after 5 min of low CPU | to 0 after 5 min without lag | |

Why the maximum is 2 for both: every pod uses the same single Ollama. On CPU, Ollama answers one request at a time;
a third pod only adds waiting. Raise the maxima together with the model capacity (GPU, vLLM, more Ollama nodes), and
the agent's `AGENT_MODEL_MAX_CONCURRENT` with them.

Rules kept: one autoscaler per Deployment (never HPA and KEDA on the same one); the Deployments managed by an
autoscaler have no `replicas` field, so `kubectl apply` does not reset what the autoscaler decided; KEDA's
`allowIdleConsumers: false` never starts more workers than partitions.

## Resources and sizing

Memory requests (what the scheduler reserves), from the manifests:

| | CPU request | Memory request | Memory limit |
|---|---|---|---|
| Cluster 1 infrastructure (incl. Ollama 6 GiB) | 3.1 | 9.2 GiB | 13.8 GiB |
| Cluster 1 microservices | 1.5 | 3.5 GiB | 5.4 GiB |
| Cluster 2 infrastructure | 0.8 | 2.6 GiB | 4.4 GiB |
| Cluster 2 microservices | 1.5 | 3.5 GiB | 5.4 GiB |
| Kubernetes itself, KEDA, metrics-server | | about 1.5 GiB per cluster | |

Hence 16 GB of Docker Desktop memory for cluster 1 and 24 GB for both.

**No CPU limits, on purpose.** Every container has a memory limit (a leak cannot take the node down) and a CPU
request (scheduling and HPA), but no CPU limit. A CPU limit throttles the JVM's garbage collector and JIT and the
model server's inference threads even when the node has idle CPU, which shows up as slow answers and failed probes.
Editors and linters warn about it; that warning is expected here. The JVMs size their heap from the memory limit
(`MaxRAMPercentage=75` in the Dockerfile).

## Security

* **Nothing of the AI infrastructure is public.** Ollama and Qdrant are `ClusterIP` services; the NodePorts for
  cluster 2 are not published to Windows. Only the gateway (18080/28080), Grafana and Prometheus are published, on
  `127.0.0.1` only.
* **NetworkPolicies**: Ollama accepts calls only from the `ecom` namespace and the model-pull Job; Qdrant only from
  `ecom` and Prometheus (metrics port). Kind's default network plugin enforces them.
* **Secrets** from `.env`, never in Git; one Secret per service with only the keys it needs. Qdrant has a separate
  read-only key for monitoring.
* **Containers**: the services run as a non-root user with a read-only root filesystem, no privilege escalation, all
  capabilities dropped; Qdrant, Redis, Prometheus and Grafana as non-root users. Ollama runs as root (its image
  needs it); it is reachable only from inside the cluster.
* **Prompts and documents are not logged**: the services keep their existing rules (no prompts or document texts in
  logs, ECS JSON logs). `OLLAMA_NO_CLOUD` keeps Ollama from sending anything to a cloud model.
* **Authorization unchanged**: the gateway checks every JWT; uploads and the Qdrant endpoints are admin only.

## Monitoring

| What to watch | Where it comes from | Dashboard |
|---|---|---|
| Chat answers per minute, time to answer, outcomes (answered, busy, escalated …), tokens in/out, tool calls and their time, guard findings, usage refusals | agent-service: `agent_*` (incl. `agent_tokens_total`), Spring AI `gen_ai_client_operation_seconds` | Spring AI |
| Model requests running and waiting, model busy refusals, request time per model, Ollama CPU/memory/restarts, probe failures | agent metrics, Spring AI metrics per model, cAdvisor, kubelet probes | Ollama |
| Points per collection, request rate/latency/errors, optimizer and update queue, memory, snapshots | Qdrant `/metrics` (read-only key) | Qdrant |
| Upload time and failures, embedding calls, `searchCompanyPolicy` tool time, ingestion lag (Phase 6) | policy/agent metrics, Kafka exporter | RAG ingestion |
| Lag per consumer group and topic, dead-letter topics, KEDA scaler errors | Kafka exporter, KEDA operator | Kafka consumer lag |

Alerts are not set up yet. Good first ones: Ollama or Qdrant pod not ready for 5 minutes; `agent_chat_busy_total`
rising for 10 minutes (more model capacity needed); a `.DLT` topic receiving messages; KEDA scaler errors; Qdrant
points of a collection dropping to 0.

## Changing a model

| Change | What it takes |
|---|---|
| **Another chat model** (e.g. a bigger Qwen) | Add it to `MODELS_TO_PULL`, run `pull-models.ps1`, change `AGENT_CHAT_MODEL`, restart agent-service. Check tool calling and the answers with the M3 smoke test and the evaluation questions first: smaller or different models call tools differently. Watch the memory: Ollama's limit is 8 GiB |
| **Another embedding model** | Not a setting change. The stored vectors only match questions embedded by the same model, and the column is `vector(768)`. Steps: a Flyway migration for the new dimension (or a new column), re-embed every chunk, a new Qdrant collection (`POLICY_QDRANT_COLLECTION`, e.g. `policy_chunks_v2`), run the retrieval evaluation, switch, then remove the old vectors. Phase 6's worker is the natural place for the re-embedding job |
| **Another provider** (vLLM, a cloud API) | `AGENT_CHAT_PROVIDER=openai`, its base URL and model in the ConfigMap, the key as `AGENT_OPENAI_API_KEY` in `.env` ([docs/11](11-model-serving-and-load-tests.md)) |

## Phase 6: asynchronous policy ingestion

Not built yet: this is the design the prepared manifests (`kubernetes/microservices/policy-ingestion-worker`) are
made for. It is a code change in policy-service and is done as its own milestone, with tests.

**Why**: an upload of a large PDF keeps the admin's request open while every chunk is embedded on CPU, and many
uploads at once compete with customer searches for Ollama. With Kafka the upload answers at once and the embedding
work is queued, retried, and scaled by KEDA.

**Flow**:

```mermaid
sequenceDiagram
    actor Admin
    participant P as policy-service (API)
    participant S as Object storage (MinIO / S3)
    participant DB as policy_db (PostgreSQL)
    participant K as Kafka
    participant W as policy-ingestion-worker
    participant O as Ollama

    Admin->>P: POST /api/v1/policies/ingest (file + metadata)
    P->>P: validate, SHA-256, duplicate/version checks (as today)
    P->>S: store the original file
    P->>DB: document PROCESSING + outbox event (one transaction)
    P-->>Admin: 202 Accepted {id, status: PROCESSING}
    DB-->>K: outbox relay → policy.document.uploaded
    K->>W: PolicyDocumentUploaded (KEDA started the worker)
    W->>DB: processed_events? already done → skip
    W->>S: read the file
    W->>W: extract text, chunk
    W->>O: embed the chunks
    W->>DB: chunks + vectors, status DRAFT/ACTIVE, processed_events (one transaction)
    W->>K: commit offset
    Note over W,DB: QdrantAutoSync copies the new ACTIVE chunks to Qdrant
```

**Event** (same envelope as every other event, [docs/04](04-kafka-events.md)):

```json
{
  "eventId": "6f1c0e9e-…",
  "eventType": "PolicyDocumentUploaded",
  "eventVersion": 1,
  "aggregateId": "42",
  "correlationId": "…",
  "occurredAt": "2026-12-20T10:15:00Z",
  "payload": {
    "documentId": 42,
    "documentKey": "electronics-returns",
    "version": "2.0",
    "sha256": "…",
    "storageKey": "policies/electronics-returns/2.0/electronics-returns-v2.pdf",
    "contentType": "application/pdf",
    "requestedStatus": "ACTIVE"
  }
}
```

The event carries a reference to the file, not the file: Kafka messages stay small, and the original is kept
(today it is not stored at all, only its name and SHA-256).

**Rules**:

* New document statuses for the work: `PROCESSING` and `FAILED` (with an error message), next to the existing
  `DRAFT`, `ACTIVE`, `SUPERSEDED`, `RETIRED`. Only `ACTIVE` stays searchable. Activating a new version and
  superseding the old one happen in the worker's final transaction, as the upload does today.
* **Idempotent**: the worker records the eventId in `processed_events` in the same transaction as the chunks; a
  redelivered event is skipped. A crash before the commit means the event comes again and the work is redone from
  the start (no half-written chunks, because they are written in one transaction).
* **Offsets** committed after the database transaction (at-least-once). `max.poll.records=1` and
  `max.poll.interval.ms=900000` (15 min) so one slow PDF does not make Kafka think the worker died.
* **Retries and dead letters** as in the other services: a few retries with back-off, then `policy.document.uploaded.DLT`
  and the document set to `FAILED`. A supervisor can upload again.
* **The outbox** goes into `policy_db` (PostgreSQL): check that the shared outbox code of `platform-events` works
  on PostgreSQL, or add a PostgreSQL migration for it.
* **Config**: profile `ingestion-worker` starts only the Kafka listener and the embedding code (no REST controllers,
  no `QdrantAutoSync`); its ConfigMap is ready. The API pods would stop embedding themselves.
* **Status for the admin**: `GET /api/v1/policies/documents/{id}` shows `PROCESSING`, then `ACTIVE` or `FAILED`;
  the web app polls it.

**Enabling it**: uncomment `policy-ingestion-worker` in `kubernetes/overlays/local-cluster-*/microservices/kustomization.yaml`
and deploy; create the topic and its `.DLT` (the services create their topics at start).

**Tests** (in addition to unit and integration tests with Testcontainers):

1. Upload 5 PDFs at once: the worker scales 0 → 2, all become `ACTIVE`, then 0 pods after 5 minutes.
2. Delete the worker pod during a document: the document is processed once (chunk count unchanged, one
   `processed_events` row).
3. Stop Ollama during a document: retries, then `FAILED` and a message on the `.DLT` topic; restart Ollama and upload
   again.
4. Upload the same file twice: the second is refused before any event (duplicate check as today).
5. Customer search during a large upload: answers stay within the usual time.

## AWS migration

The same bases with an `overlays/aws-*` overlay; what changes:

| Local (Kind) | AWS | Notes |
|---|---|---|
| Kind cluster | **EKS**, managed node groups (or Karpenter) | One CPU node group for services; a GPU node group for the model server |
| Ollama on CPU | **vLLM on GPU** nodes (g5/g6, NVIDIA device plugin, DCGM exporter), or Amazon Bedrock | agent-service switches with `AGENT_CHAT_PROVIDER=openai`. Keep embeddings and chat on separate deployments so they scale separately |
| Qdrant StatefulSet | Qdrant Cloud on AWS, or Qdrant on EKS in distributed mode with EBS gp3 volumes and scheduled snapshots to S3 | Still a copy of PostgreSQL |
| MySQL StatefulSet | **Amazon RDS for MySQL** (Multi-AZ) | One database and user per service, as now |
| PostgreSQL + pgvector | **Amazon RDS for PostgreSQL** with the pgvector extension | |
| Redis | **Amazon ElastiCache** for Redis/Valkey | TLS and AUTH |
| Kafka StatefulSet | **Amazon MSK** (or MSK Serverless) | KEDA's Kafka scaler supports MSK with IAM/SASL; topics with more partitions for more workers |
| Original policy files (Phase 6) | **Amazon S3** | MinIO locally with the same S3 API |
| Secrets from `.env` | **AWS Secrets Manager** + External Secrets Operator, pods authenticated with **EKS Pod Identity / IRSA** | No passwords in Git or on laptops |
| NodePort on localhost | **AWS Load Balancer Controller** (ALB, HTTPS with ACM) or Gateway API | Only the gateway is public; Ollama/vLLM and Qdrant stay private |
| Images loaded with `kind load` | **Amazon ECR**, built and scanned in CI | Tags per commit instead of `:dev` |
| Prometheus + Grafana in the cluster | Amazon Managed Service for Prometheus + Amazon Managed Grafana (or keep them), CloudWatch Container Insights | Same dashboards |
| `emptyDir` Grafana, local-path volumes | EBS gp3 through the EBS CSI driver, with backups | |
| Ephemeral JWT key in user-service | Signing key in Secrets Manager (`JWT_PRIVATE_KEY_LOCATION`) | Then user-service can have more than one pod |

Order: ECR and CI first, then managed data stores (RDS, ElastiCache, MSK), then EKS with the services, then the GPU
model server, then switch traffic. Each step can be tested on its own.

## Phases

| Phase | What | Status |
|---|---|---|
| 1 | Kind clusters, namespaces, data stores, Kafka | done (manifests, scripts) |
| 2 | Ollama (models on a volume, pull Job) and Qdrant (volume, API keys) | done |
| 3 | The seven services on Kubernetes, configuration and Secrets, HPA for agent-service | done |
| 4 | Prometheus, Grafana dashboards, Kafka exporter, KEDA installed | done |
| 5 | Second cluster sharing Ollama and Qdrant | done |
| 6 | Asynchronous policy ingestion through Kafka with the KEDA-scaled worker | designed, manifests prepared; code change next |
| 7 | AWS (EKS) | planned ([AWS migration](#aws-migration)) |

"Done" means written and checked offline (every overlay renders with `kubectl kustomize`, the PowerShell scripts
parse, the patches give the expected objects). Run the tests in [kubernetes/README.md](../kubernetes/README.md#test-it)
on a running cluster before relying on it, starting with `kubectl apply --dry-run=server`.

## Deliverables

What section 36 of the requirement asks for, and where it is:

| Deliverable | Where |
|---|---|
| Updated architecture diagram | [Architecture](#architecture) |
| Kubernetes directory structure | [kubernetes/README.md](../kubernetes/README.md#folder-layout) |
| Deployment configurations (Spring AI, RAG, Ollama, Qdrant, ingestion) | `kubernetes/microservices/*`, `kubernetes/infrastructure/{ollama,qdrant}` |
| KEDA ScaledObject | [policy-ingestion-worker/scaledobject.yaml](../kubernetes/microservices/policy-ingestion-worker/scaledobject.yaml), test: [tests/keda-smoke-test.yaml](../kubernetes/tests/keda-smoke-test.yaml) |
| HPA | [agent-service/hpa.yaml](../kubernetes/microservices/agent-service/hpa.yaml) |
| Prometheus configuration | [infrastructure/prometheus](../kubernetes/infrastructure/prometheus/configmap.yaml) |
| Grafana dashboards | [infrastructure/grafana/dashboards](../kubernetes/infrastructure/grafana/dashboards) |
| Model initialisation scripts | [ollama/model-pull-job.yaml](../kubernetes/infrastructure/ollama/model-pull-job.yaml), [scripts/pull-models.ps1](../kubernetes/scripts/pull-models.ps1) |
| Ingestion and RAG query test examples | [kubernetes/README.md – RAG](../kubernetes/README.md#rag), [Phase 6 tests](#phase-6-asynchronous-policy-ingestion) |
| Image build and deploy scripts | [build-images.ps1](../kubernetes/scripts/build-images.ps1), [deploy.ps1](../kubernetes/scripts/deploy.ps1), [create-clusters.ps1](../kubernetes/scripts/create-clusters.ps1) |
| Windows PowerShell instructions | [kubernetes/README.md](../kubernetes/README.md) |
| Troubleshooting | [kubernetes/README.md – Troubleshooting](../kubernetes/README.md#troubleshooting) |
| AWS migration recommendations | [AWS migration](#aws-migration) |

## Versions

Checked in December 2026.

| Component | Version | Why this one |
|---|---|---|
| kind | v0.33.0 | current release |
| Kubernetes (Kind node) | 1.36.4, pinned by digest | KEDA 2.21 supports 1.34–1.36; kind's default is 1.37 |
| KEDA | 2.21.2 | current release |
| metrics-server | 0.9.2 | current release; `--kubelet-insecure-tls` added for Kind only |
| Ollama | 0.40.22 | tested version; newer patch releases exist, update deliberately |
| Qdrant | 1.20.4 (unprivileged image) | matches the Java client 1.20.x |
| Prometheus | 3.17.0 | |
| Grafana | 13.3.3 | same as the Compose monitoring stack |
| Kafka exporter | 1.12.0 | supports Kafka 4 (`--kafka.version=4.0.0`) |
| MySQL, PostgreSQL + pgvector, Redis, Kafka | 8.4, 17, 7.4, 4.4.0 | same as Docker Compose |
