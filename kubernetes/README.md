# Kubernetes (Kind) deployment

Runs the whole platform on one or two local Kubernetes clusters made with [Kind](https://kind.sigs.k8s.io/):
the seven microservices, MySQL, PostgreSQL + pgvector, Redis, Kafka, Ollama, Qdrant, Prometheus and Grafana, plus
KEDA and metrics-server for autoscaling. Docker Compose (main [README](../README.md)) stays the everyday way to
develop; this folder is for learning and testing how the platform behaves on Kubernetes before AWS (EKS).

Why it is built this way, what was corrected in the original requirement, and the AWS plan:
[docs/14-kubernetes-ai-deployment.md](../docs/14-kubernetes-ai-deployment.md).

Every command on this page is for **Windows PowerShell** from the repository root, unless it says Git Bash.

## Contents

* [Before you start](#before-you-start)
* [Quick start (cluster 1)](#quick-start-cluster-1)
* [The second cluster](#the-second-cluster)
* [What runs where](#what-runs-where)
* [Folder layout](#folder-layout)
* [Everyday tasks](#everyday-tasks): rebuild a service, change a setting, change a model
* [Test it](#test-it): Ollama, Qdrant, RAG, chat, KEDA, HPA, regression, server-side validation
* [Monitoring](#monitoring)
* [Backup and restore](#backup-and-restore)
* [Troubleshooting](#troubleshooting)
* [Delete everything](#delete-everything)

## Before you start

| Tool | Version used | Check |
|---|---|---|
| Docker Desktop (WSL 2 engine) | 4.x | `docker info` |
| kind | v0.33.0 | `kind version` |
| kubectl | v1.36 | `kubectl version --client` |
| Git Bash (comes with Git for Windows) | any | for the `scripts/*.sh` smoke tests |

Maven and a JDK are **not** needed: the images are built inside Docker.

**Memory.** Kind runs every cluster inside Docker Desktop, so Docker Desktop needs the memory:

| What | Docker Desktop memory |
|---|---|
| Cluster 1 (everything, incl. Ollama with `qwen3.5:4b`) | at least 16 GB |
| Cluster 1 + cluster 2 | at least 24 GB |

With the WSL 2 engine the limit is set in `%UserProfile%\.wslconfig`, then `wsl --shutdown` and start Docker Desktop
again:

```ini
[wsl2]
memory=24GB
processors=8
```

Stop the Docker Compose stack while the clusters run (`docker compose stop`): both together rarely fit. Their ports do
not clash (Kind uses 18080, 13000, 19090, 28080, 29090), so stopping it is only about memory.

**Secrets.** The deploy script makes the Kubernetes Secrets from your `.env` file (the same one Docker Compose uses).
Nothing secret is stored in this folder. Kubernetes needs two values Docker Compose does not; add them to `.env`
(see the "Kubernetes (Kind)" section of [.env.example](../.env.example)):

```dotenv
QDRANT_READ_ONLY_API_KEY=<another long random value, different from QDRANT_API_KEY>
GRAFANA_ADMIN_PASSWORD=<a password for the Grafana user admin>
```

Also replace `QDRANT_API_KEY` if it still has the example value: the script warns about it. One way to make a random
value: `[Convert]::ToBase64String((1..32 | ForEach-Object { Get-Random -Maximum 256 }))`.

If PowerShell refuses to run the scripts ("running scripts is disabled"), allow them for this window only:
`Set-ExecutionPolicy -Scope Process Bypass`.

## Quick start (cluster 1)

```powershell
# 1. Create the cluster (about 1 minute)
.\kubernetes\scripts\create-clusters.ps1

# 2. Build the seven service images and load them into the cluster (first time: 10-15 minutes)
.\kubernetes\scripts\build-images.ps1

# 3. Deploy everything in order and wait for it (first time: 15-30 minutes, most of it the 4 GB model download)
.\kubernetes\scripts\deploy.ps1 -Cluster 1

# 4. Upload the sample policies (in Git Bash)
bash scripts/ingest-sample-policies.sh http://localhost:18080
```

Then open:

| What | URL | Login |
|---|---|---|
| API gateway | http://localhost:18080 | sample accounts from the main [README](../README.md#sample-accounts-development-only), password `Password123!` |
| Swagger UI | http://localhost:18080/swagger-ui.html | |
| Grafana | http://localhost:13000 | `admin` / `GRAFANA_ADMIN_PASSWORD` from `.env` |
| Prometheus | http://localhost:19090 | none (local only) |

To use the web app against the cluster, set `API_GATEWAY_URL=http://localhost:18080` in `frontend/.env` and start it
as in the [frontend README](../frontend/README.md).

`deploy.ps1` is safe to run again at any time: it only changes what differs. It always deploys in this order:
metrics-server and KEDA → namespaces → Secrets → databases, Kafka, Ollama, Qdrant, monitoring → wait for the
models → microservices.

All commands below use kubectl's current context. `create-clusters.ps1` leaves it on the last cluster it created;
switch with `kubectl config use-context kind-ecom-1` (or `kind-ecom-2`).

## The second cluster

Cluster 2 is the "second environment" of the requirement: its own microservices, databases, Kafka and Prometheus,
but **no Ollama, Qdrant or Grafana**. It uses the Ollama and Qdrant of cluster 1, and the Grafana of cluster 1 shows
both clusters (the *Cluster* drop-down at the top of every dashboard).

```powershell
.\kubernetes\scripts\create-clusters.ps1 -Clusters 2      # or -Clusters 1,2 to create both at once
.\kubernetes\scripts\build-images.ps1                     # loads the images into every ecom-* cluster
.\kubernetes\scripts\deploy.ps1 -Cluster 2                # cluster 1 must be running
bash scripts/ingest-sample-policies.sh http://localhost:28080   # Git Bash: cluster 2 has its own policy database
```

| What | URL |
|---|---|
| API gateway | http://localhost:28080 |
| Prometheus | http://localhost:29090 |

How cluster 2 reaches cluster 1: both Kind clusters are containers on the same Docker network (`kind`). Ollama and
Qdrant have NodePorts on cluster 1 (31434, 31633, 31634) that are **not** published to Windows, so only the other
Kind cluster can reach them, not your browser or your network. Cluster 2 calls `ecom-1-control-plane:31434`
(Ollama) and `ecom-1-control-plane:31634` (Qdrant gRPC). Its policies go to its own Qdrant collection,
`policy_chunks_ecom_2`, because the automatic Qdrant sync of each cluster would otherwise delete the other cluster's
points. Details and the alternative (Ollama and Qdrant in each cluster) in
[docs/14](../docs/14-kubernetes-ai-deployment.md#two-local-clusters).

## What runs where

| Namespace | What | Kind | Replicas | Storage |
|---|---|---|---|---|
| `ecom` | user, order, inventory, policy, notification services, api-gateway | Deployment | 1 | none |
| `ecom` | agent-service (Spring AI) | Deployment + HPA | 1-2 (CPU) | none |
| `ecom` | policy-ingestion-worker (Phase 6, **not deployed yet**) | Deployment + KEDA ScaledObject | 0-2 (Kafka lag) | none |
| `ecom-data` | MySQL 8.4, PostgreSQL 17 + pgvector, Redis 7.4, Kafka 4.4 (KRaft) | StatefulSet | 1 | PVC each |
| `ecom-ai` | Ollama 0.40.22 (cluster 1 only) | StatefulSet | 1, never autoscaled | PVC 20 Gi (models) |
| `ecom-ai` | Qdrant 1.20.4 (cluster 1 only) | StatefulSet | 1, never autoscaled | PVC 5 Gi (storage + snapshots) |
| `monitoring` | Prometheus 3.17, Kafka exporter, Grafana 13.3 (cluster 1 only) | StatefulSet / Deployment | 1 | Prometheus PVC 5 Gi |
| `keda` | KEDA 2.21.2 operator | Deployment | 1 | |
| `kube-system` | metrics-server 0.9.2 (for the HPA) | Deployment | 1 | |

The services find each other by full DNS names, for example `http://policy-service.ecom.svc.cluster.local:8084`
(ConfigMap `platform-config` in [microservices/common](microservices/common/configmap.yaml)). Ollama and Qdrant
addresses are in ConfigMap `ai-endpoints` in the same file; Kubernetes never publishes either to the outside world.

## Folder layout

```text
kubernetes/
  kind/                     cluster-1.yaml, cluster-2.yaml: Kind clusters (node image pinned to Kubernetes 1.36)
  infrastructure/           one folder per component, each a kustomization (base)
    namespaces/             ecom, ecom-data, ecom-ai, monitoring
    mysql/ postgres/ redis/ kafka/       StatefulSet + Service each
    ollama/                 StatefulSet, Service, ConfigMap (models, server settings), model-pull Job, NetworkPolicy
    qdrant/                 StatefulSet, Service, NetworkPolicy (API keys come from a Secret made by deploy.ps1)
    prometheus/             config, RBAC, StatefulSet, Service, Kafka exporter
    grafana/                data sources, dashboard provider, Deployment, dashboards/*.json
    keda/ metrics-server/   the cluster add-ons, pinned versions
  microservices/            one folder per service (base); common/ = shared ConfigMaps
    agent-service/          also hpa.yaml
    policy-ingestion-worker/  Phase 6: Deployment + KEDA ScaledObject, prepared but not deployed
  overlays/
    local-cluster-1/        infrastructure/ and microservices/: what cluster 1 runs, with its NodePorts
    local-cluster-2/        the same for cluster 2: no Ollama, Qdrant or Grafana; uses cluster 1's
  scripts/                  create-clusters.ps1, build-images.ps1, deploy.ps1, pull-models.ps1
  tests/                    keda-smoke-test.yaml
```

**Apply overlays, never the base folders**: `kubectl apply -k kubernetes/overlays/local-cluster-1/infrastructure`
(that is what `deploy.ps1` does). Applying a base folder such as `infrastructure/ollama` directly would remove the
NodePorts and the cluster-2 network rules that the overlay adds. A later AWS setup gets its own overlay
(`overlays/aws-dev/...`) over the same bases.

## Everyday tasks

### Rebuild and redeploy a service after a code change

```powershell
mvn verify                                                     # the image build skips the tests
.\kubernetes\scripts\build-images.ps1 -Services agent-service -Restart
```

The images are tagged `ecom/<service>:dev` and copied straight into the clusters (`kind load`), so no registry is
needed. `-Restart` restarts the service's pods so they use the new image.

### Change a setting

Settings that are not secret live in ConfigMaps: `microservices/common/configmap.yaml` (addresses shared by all
services) and `microservices/<service>/configmap.yaml` (agent-service and policy-service). Edit the file, run
`deploy.ps1` again, then restart the service, because a running pod does not re-read its environment:

```powershell
kubectl -n ecom rollout restart deployment/agent-service
```

Secrets: change the value in `.env`, run `deploy.ps1` again, then restart the services that use it.

### Change or add a model

1. Add the model to `MODELS_TO_PULL` in [infrastructure/ollama/configmap.yaml](infrastructure/ollama/configmap.yaml).
2. Download it into the cluster: `.\kubernetes\scripts\pull-models.ps1` (shows the download, waits until done).
3. Chat model: set `AGENT_CHAT_MODEL` in [microservices/agent-service/configmap.yaml](microservices/agent-service/configmap.yaml),
   run `deploy.ps1 -Cluster 1` and restart agent-service. Test with the
   [chat test](#chat) and the evaluation questions before you keep it.
4. **Embedding model: do not just change it.** Stored vectors only match questions embedded with the same model.
   A different embedding model (or different dimensions) means a database migration, embedding every chunk again,
   and a new Qdrant collection. See [docs/14](../docs/14-kubernetes-ai-deployment.md#changing-a-model).

Models stay on the Ollama volume (`models-ollama-0`) across pod restarts and node restarts. Remove one you no longer
need: `kubectl -n ecom-ai exec ollama-0 -- ollama rm <model>`.

## Test it

### Ollama

```powershell
# Which models are downloaded, which are loaded in memory
kubectl -n ecom-ai exec ollama-0 -- ollama list
kubectl -n ecom-ai exec ollama-0 -- ollama ps

# Call the API from Windows through a temporary tunnel (port 11435, so it does not clash with a local Ollama)
Start-Job { kubectl -n ecom-ai port-forward svc/ollama 11435:11434 } | Out-Null; Start-Sleep 3

# Embedding: expect 768 numbers
$embed = Invoke-RestMethod http://localhost:11435/api/embed -Method Post -ContentType 'application/json' `
    -Body '{"model":"nomic-embed-text:v1.5","input":"Can I return an opened laptop?"}'
$embed.embeddings[0].Count

# Chat (CPU only: 10-60 seconds)
$chat = Invoke-RestMethod http://localhost:11435/api/chat -Method Post -ContentType 'application/json' -TimeoutSec 300 `
    -Body '{"model":"qwen3.5:4b","messages":[{"role":"user","content":"Say hello in five words."}],"stream":false,"think":false}'
$chat.message.content

Get-Job | Stop-Job -PassThru | Remove-Job    # close the tunnel
```

**Models survive a restart**: delete the pod, wait, list again. The models are still there and nothing is
downloaded:

```powershell
kubectl -n ecom-ai delete pod ollama-0
kubectl -n ecom-ai rollout status statefulset/ollama
kubectl -n ecom-ai exec ollama-0 -- ollama list
```

### Qdrant

Qdrant needs its API key for every call except the health checks. Read it from the Secret into a variable (it is not
printed) and open a tunnel on port 16333:

```powershell
$qdrantKey = [Text.Encoding]::UTF8.GetString([Convert]::FromBase64String(
    (kubectl -n ecom-ai get secret qdrant-secrets -o jsonpath='{.data.QDRANT__SERVICE__API_KEY}')))
$h = @{ 'api-key' = $qdrantKey }
Start-Job { kubectl -n ecom-ai port-forward svc/qdrant 16333:6333 } | Out-Null; Start-Sleep 3

Invoke-RestMethod http://localhost:16333/readyz                       # no key needed
(Invoke-RestMethod http://localhost:16333/collections -Headers $h).result.collections
```

The dashboard is at http://localhost:16333/dashboard while the tunnel is open (it asks for the key).

A test collection: create it, store three points with metadata, search with a filter, delete it.

```powershell
$q = 'http://localhost:16333/collections/k8s_test'
Invoke-RestMethod $q -Method Put -Headers $h -ContentType 'application/json' `
    -Body '{"vectors":{"size":4,"distance":"Cosine"}}'
Invoke-RestMethod "$q/points?wait=true" -Method Put -Headers $h -ContentType 'application/json' -Body @'
{"points":[
 {"id":1,"vector":[0.9,0.1,0.1,0.1],"payload":{"category":"electronics","status":"ACTIVE"}},
 {"id":2,"vector":[0.8,0.2,0.1,0.1],"payload":{"category":"electronics","status":"RETIRED"}},
 {"id":3,"vector":[0.1,0.9,0.1,0.1],"payload":{"category":"general","status":"ACTIVE"}}]}
'@
# Only ACTIVE electronics points: expect id 1 only
(Invoke-RestMethod "$q/points/query" -Method Post -Headers $h -ContentType 'application/json' -Body @'
{"query":[0.9,0.1,0.1,0.1],"limit":3,"with_payload":true,
 "filter":{"must":[{"key":"category","match":{"value":"electronics"}},{"key":"status","match":{"value":"ACTIVE"}}]}}
'@).result.points
Invoke-RestMethod $q -Method Delete -Headers $h
```

**Data survives a restart**: count the policy points, delete the pod, count again:

```powershell
(Invoke-RestMethod http://localhost:16333/collections/policy_chunks -Headers $h).result.points_count
Get-Job | Stop-Job -PassThru | Remove-Job
kubectl -n ecom-ai delete pod qdrant-0
kubectl -n ecom-ai rollout status statefulset/qdrant
Start-Job { kubectl -n ecom-ai port-forward svc/qdrant 16333:6333 } | Out-Null; Start-Sleep 3
(Invoke-RestMethod http://localhost:16333/collections/policy_chunks -Headers $h).result.points_count
```

The application's own Qdrant endpoints (admin only) work through the gateway exactly as in
[docs/12-qdrant.md](../docs/12-qdrant.md), with `http://localhost:18080` instead of `localhost:8080`.

### RAG

The Milestone 2 smoke test checks policy search end to end through the gateway: relevant answers with sources,
`noRelevantPolicyFound` for an unrelated question, customers refused (403) for uploads and document lists, and
duplicate or older versions refused (409). In **Git Bash**, after `ingest-sample-policies.sh`:

```bash
bash scripts/smoke-test-m2.sh http://localhost:18080
```

By hand, in PowerShell:

```powershell
$gw = 'http://localhost:18080'
function Get-Token([string]$email) {
    (Invoke-RestMethod "$gw/api/v1/auth/login" -Method Post -ContentType 'application/json' `
        -Body (@{ email = $email; password = 'Password123!' } | ConvertTo-Json)).accessToken
}
$admin = @{ Authorization = 'Bearer ' + (Get-Token 'admin@example.com') }
$alice = @{ Authorization = 'Bearer ' + (Get-Token 'alice@example.com') }

# A policy question: the best passages and where they come from
$r = Invoke-RestMethod "$gw/api/v1/policies/search" -Method Post -Headers $alice -ContentType 'application/json' `
    -Body '{"query":"Can I return an opened laptop?","category":"electronics"}'
$r.results | Select-Object rank, score, @{ n = 'source'; e = { $_.source.title + ' v' + $_.source.version } }

# Unrelated question: expect noRelevantPolicyFound = True and no results
(Invoke-RestMethod "$gw/api/v1/policies/search" -Method Post -Headers $alice -ContentType 'application/json' `
    -Body '{"query":"What is the capital of France?"}').noRelevantPolicyFound

# A customer may not use the Qdrant admin endpoints: expect 403
try { Invoke-RestMethod "$gw/api/v1/policies/qdrant" -Headers $alice } catch { $_.Exception.Response.StatusCode.value__ }

# Versions: the documents and their status (ACTIVE, SUPERSEDED, RETIRED ...)
(Invoke-RestMethod "$gw/api/v1/policies/documents" -Headers $admin).content |
    Select-Object id, documentKey, version, status
```

Uploading the sample policies again (`ingest-sample-policies.sh`) shows `unchanged` for every file: the same file
under the same version is recognised (HTTP 200) and nothing is embedded twice. A new version of a document replaces
the old one in search (`general-returns` 1.0 → 2.0 in the sample data), and `POST
/api/v1/policies/documents/{id}/retire` with `{"reason":"..."}` removes a document from search; the Qdrant copy
follows within a minute (automatic sync). More in [docs/06-rag-flow.md](../docs/06-rag-flow.md).

### Chat

```powershell
$body = @{ sessionId = 'k8s-test-' + (Get-Random); message = 'What is your return policy for electronics?' } | ConvertTo-Json
$answer = Invoke-RestMethod "$gw/api/v1/agent/chat" -Method Post -Headers $alice -ContentType 'application/json' `
    -Body $body -TimeoutSec 300
$answer | ConvertTo-Json -Depth 5
```

On CPU an answer takes 20-90 seconds. A second message while one is running may get `503 ASSISTANT_BUSY`: that is
the flow control protecting the single Ollama ([docs/05](../docs/05-agent-workflow.md#when-the-assistant-is-busy)).

### KEDA

The real Kafka consumer that KEDA will scale (policy-ingestion-worker) comes with Phase 6. Until then this test
shows KEDA scaling a stand-in Deployment from Kafka consumer lag: 0 → 2 → 0 pods.

```powershell
# 1. A test topic with 3 partitions, and the stand-in Deployment + ScaledObject
kubectl -n ecom-data exec kafka-0 -- /opt/kafka/bin/kafka-topics.sh --bootstrap-server localhost:9092 `
    --create --topic keda-smoke-test --partitions 3 --replication-factor 1
kubectl apply -f kubernetes/tests/keda-smoke-test.yaml
kubectl -n ecom get scaledobject keda-smoke-test     # READY True, ACTIVE False; the Deployment has 0 pods

# 2. Ten messages that the consumer group keda-smoke-test has not read = lag 10
kubectl -n ecom-data exec kafka-0 -- /opt/kafka/bin/kafka-producer-perf-test.sh --topic keda-smoke-test `
    --num-records 10 --record-size 20 --throughput -1 --producer-props bootstrap.servers=localhost:9092
kubectl -n ecom get deployment keda-smoke-test -w   # within ~20 s: 2/2 (max 2). Ctrl+C to stop watching

# 3. "Read" everything: move the group's offsets to the end = lag 0
kubectl -n ecom-data exec kafka-0 -- /opt/kafka/bin/kafka-consumer-groups.sh --bootstrap-server localhost:9092 `
    --group keda-smoke-test --topic keda-smoke-test --reset-offsets --to-latest --execute
kubectl -n ecom get deployment keda-smoke-test -w   # after the 30 s cooldown: 0/0

# 4. Clean up
kubectl delete -f kubernetes/tests/keda-smoke-test.yaml
kubectl -n ecom-data exec kafka-0 -- /opt/kafka/bin/kafka-topics.sh --bootstrap-server localhost:9092 `
    --delete --topic keda-smoke-test
```

Lag 10 with `lagThreshold: "2"` asks for 5 pods; KEDA allows at most `maxReplicaCount` (2) and never more pods than
partitions. KEDA's own view: `kubectl -n ecom get hpa keda-hpa-keda-smoke-test` and
`kubectl -n keda logs deploy/keda-operator`. The Grafana dashboard *Kafka consumer lag* shows the lag too.

Once Phase 6 exists, the same test runs with the real worker: upload a few policies, watch
`kubectl -n ecom get deploy policy-ingestion-worker -w` scale up while the documents are `PROCESSING` and back to 0
after they are `ACTIVE`; stop the worker mid-way (`kubectl -n ecom delete pod -l app=policy-ingestion-worker`) and
check that no document is processed twice. The test plan is in
[docs/14](../docs/14-kubernetes-ai-deployment.md#phase-6-asynchronous-policy-ingestion).

### HPA (agent-service)

The HPA adds a second agent-service pod when the pods use more than 70% of their requested CPU. Chat traffic alone
rarely does that (the pods mostly wait for Ollama), so this test burns CPU inside the pod for four minutes:

```powershell
kubectl -n ecom get hpa agent-service           # TARGETS cpu: x%/70%, REPLICAS 1
kubectl -n ecom exec deploy/agent-service -c agent-service -- timeout 240 sh -c 'while :; do :; done'
# in a second window:
kubectl -n ecom get hpa agent-service -w        # about 1-2 minutes later: REPLICAS 2
```

When the loop ends, the second pod is removed after 5 minutes of low CPU (the scale-down window in
[hpa.yaml](microservices/agent-service/hpa.yaml)). If `TARGETS` shows `<unknown>`, metrics-server is not ready yet:
`kubectl top pods -n ecom` must work first.

### Regression: the existing smoke tests

The milestone smoke tests run against the cluster unchanged; pass the gateway address. In **Git Bash**:

```bash
bash scripts/smoke-test-m1.sh http://localhost:18080
bash scripts/smoke-test-m2.sh http://localhost:18080
bash scripts/smoke-test-m3.sh http://localhost:18080
bash scripts/smoke-test-m4.sh http://localhost:18080
```

* M3 and M4 change sample data, as they do with Docker Compose. Run them in this order on a fresh deployment.
* M4's last section reads Kafka and MySQL through `docker compose`; it is skipped when the Compose stack is stopped.
  With the Compose stack running it would check the **Compose** Kafka, not the cluster's, so stop it first.
* M5 also reads each service's own port (8081-8086) and the gateway management port (8091). Open the tunnels in
  PowerShell first, run the test in Git Bash, then close them:

```powershell
$forwards = 'svc/user-service:8081', 'svc/order-service:8082', 'svc/inventory-service:8083', 'svc/policy-service:8084',
    'svc/agent-service:8085', 'svc/notification-service:8086', 'deploy/api-gateway:8091'
foreach ($f in $forwards) {
    $target, $port = $f -split ':'
    Start-Job -ScriptBlock { param($t, $p) kubectl -n ecom port-forward $t "${p}:${p}" } -ArgumentList $target, $port | Out-Null
}
# Git Bash:  bash scripts/smoke-test-m5.sh http://localhost:18080
Get-Job | Stop-Job -PassThru | Remove-Job
```

Unit and integration tests do not depend on Kubernetes: `mvn verify` as before.

### Validate the manifests against the cluster

`kubectl kustomize <folder>` only checks that a folder renders. Once a cluster runs, let the API server check every
object without changing anything:

```powershell
kubectl apply -k kubernetes/overlays/local-cluster-1/infrastructure --dry-run=server
kubectl apply -k kubernetes/overlays/local-cluster-1/microservices --dry-run=server
kubectl apply -k kubernetes/microservices/policy-ingestion-worker --dry-run=server -n ecom
```

## Monitoring

Prometheus (one per cluster) collects:

| Source | How | What |
|---|---|---|
| The seven services | annotations `prometheus.io/scrape`, `/actuator/prometheus` | Spring AI (`gen_ai_client_*`), agent metrics (`agent_*`), JVM, HTTP, circuit breakers, Kafka listeners |
| Qdrant | `/metrics` with the **read-only** API key | collections, points, request rates and latency, memory |
| Kafka | Kafka exporter | consumer-group lag per topic, including `.DLT` dead-letter topics |
| KEDA | operator metrics | scaler activity and errors |
| Every container, incl. Ollama | kubelet / cAdvisor | CPU, memory, restarts, probe results |

Ollama has no Prometheus endpoint. Its dashboard is built from what the callers measure (Spring AI request time and
tokens per model, the agent's waiting queue) and from the container's CPU and memory. With a GPU you would add the
NVIDIA DCGM exporter.

Grafana (cluster 1, folder **AI platform**): *Spring AI*, *Ollama*, *Qdrant*, *RAG ingestion*, *Kafka consumer lag*.
The *Cluster* drop-down switches between the Prometheus of cluster 1 and cluster 2. The dashboards are files in
[infrastructure/grafana/dashboards](infrastructure/grafana/dashboards); change them there and run `deploy.ps1`
(changes made in the Grafana UI are lost when the pod restarts).

Logs: `kubectl -n ecom logs deploy/agent-service -f`. The services log JSON (ECS format); Grafana Loki is not part of
this setup yet (see [monitoring/README.md](../monitoring/README.md) for the Compose version).

## Backup and restore

Kind keeps every volume **inside the cluster's node container**. A pod restart, a Docker Desktop restart or a
Windows restart keeps the data; `kind delete cluster` deletes it. Back up what matters before that.

The databases are the only data that cannot be made again. Qdrant is a copy of PostgreSQL, and the models can be
downloaded again.

In **Git Bash** (it keeps the files byte for byte; `MSYS_NO_PATHCONV=1` stops Git Bash from rewriting `/tmp` paths):

```bash
mkdir -p backup
# PostgreSQL policy_db (policies, chunks, vectors)
kubectl -n ecom-data exec postgres-0 -- pg_dump -U postgres -d policy_db -Fc > backup/policy_db.dump
# MySQL, every service database
MSYS_NO_PATHCONV=1 kubectl -n ecom-data exec mysql-0 -- sh -c \
  'exec mysqldump -uroot -p"$MYSQL_ROOT_PASSWORD" --single-transaction --routines \
   --databases user_db order_db inventory_db agent_db notification_db' > backup/mysql.sql
```

Restore into a freshly deployed cluster (stop the services first so nothing writes meanwhile):

```bash
kubectl -n ecom scale deployment --all --replicas=0
kubectl -n ecom-data exec -i postgres-0 -- pg_restore -U postgres -d policy_db --clean --if-exists < backup/policy_db.dump
MSYS_NO_PATHCONV=1 kubectl -n ecom-data exec -i mysql-0 -- sh -c 'exec mysql -uroot -p"$MYSQL_ROOT_PASSWORD"' < backup/mysql.sql
```

Then start the services again (the HPA cannot start agent-service from 0 pods, so start every Deployment yourself):

```bash
kubectl -n ecom scale deployment --all --replicas=1
```

**Qdrant** needs no restore: policy-service copies the active chunks from PostgreSQL into an empty or missing
collection by itself within a minute (or call `POST /api/v1/policies/qdrant/sync` as admin). Qdrant snapshots are
still useful to learn, or for data that only exists in Qdrant later (open the Qdrant tunnel and `$h` as in
[the Qdrant test](#qdrant)):

```powershell
# Create a snapshot (stored on the Qdrant volume, under /qdrant/snapshots), list, download
$snap = (Invoke-RestMethod http://localhost:16333/collections/policy_chunks/snapshots -Method Post -Headers $h).result.name
(Invoke-RestMethod http://localhost:16333/collections/policy_chunks/snapshots -Headers $h).result
Invoke-WebRequest "http://localhost:16333/collections/policy_chunks/snapshots/$snap" -Headers $h -OutFile "policy_chunks.snapshot"
# Restore from the uploaded file (curl.exe comes with Windows)
curl.exe -X POST "http://localhost:16333/collections/policy_chunks/snapshots/upload?priority=snapshot" `
    -H "api-key: $qdrantKey" -F "snapshot=@policy_chunks.snapshot"
```

## Troubleshooting

Start with `kubectl get pods -A`, then `kubectl -n <namespace> describe pod <pod>` (the *Events* at the bottom) and
`kubectl -n <namespace> logs <pod>` (`--previous` for the run before a restart).

| Symptom | Cause and fix |
|---|---|
| `ErrImageNeverPulled` / `ImagePullBackOff` on a service | The image is not in the cluster. Run `build-images.ps1` (it loads into every `ecom-*` cluster that exists, so create the cluster first). |
| Pod `Pending`, event `Insufficient memory` or `Insufficient cpu` | Docker Desktop has too little memory ([Before you start](#before-you-start)). Check with `kubectl describe node`. |
| agent-service or policy-service stays in `Init:0/1` | The init container waits for its model in Ollama: `kubectl -n ecom logs deploy/agent-service -c wait-for-model`. Check the download: `kubectl -n ecom-ai logs job/ollama-model-pull`. After 15 minutes it starts anyway and the service reports the model missing. |
| Job `ollama-model-pull` failed | Usually no internet or no disk space. Run `pull-models.ps1` again; it replaces the job (a finished Job cannot be changed, so `kubectl apply` alone fails with "field is immutable"). |
| A service restarts again and again (`CrashLoopBackOff`) | `kubectl -n ecom logs <pod> --previous`. Most often a database password: the Secrets are made from `.env` when `deploy.ps1` runs, and MySQL/PostgreSQL only take the passwords the **first** time they start. After changing a database password in `.env`, delete the database volume or change the password in the database too. |
| `... missing in .env` when running `deploy.ps1` | Add the key named in the message; see the "Kubernetes (Kind)" section of `.env.example`. |
| policy-service logs `401` / `Unauthenticated` from Qdrant | `QDRANT_API_KEY` differs between the two Secrets: run `deploy.ps1 -Cluster 1` again (it writes both), then restart policy-service and Qdrant. |
| Qdrant panel in Grafana empty | Prometheus target `qdrant` down: http://localhost:19090/targets. The read-only key (`QDRANT_READ_ONLY_API_KEY`) is missing or wrong. |
| Cluster 2: policy-service or agent-service cannot reach Ollama/Qdrant | Test from cluster 2: `kubectl --context kind-ecom-2 -n ecom run net-test --rm -it --restart=Never --image=curlimages/curl:8.24.0 -- curl -s http://ecom-1-control-plane:31434/api/version`. If the name does not resolve, use cluster 1's IP instead: `docker inspect -f '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}' ecom-1-control-plane` and put it in `OLLAMA_BASE_URL` / `QDRANT_HOST` in `overlays/local-cluster-2/microservices/shared-ai.yaml`. If it resolves but times out, see the next row. |
| Cluster 2 times out on 31434/31634 | The NetworkPolicies of cluster 1 let in only `172.16.0.0/12` from outside the cluster (Docker's usual range). Check the Kind network: `docker network inspect kind -f '{{(index .IPAM.Config 0).Subnet}}'`; if it is different, change the `ipBlock` in `overlays/local-cluster-1/infrastructure/kustomization.yaml` and deploy cluster 1 again. |
| Something cannot connect and you suspect a NetworkPolicy | List them: `kubectl get networkpolicy -A`. Test without them for a moment: `kubectl -n ecom-ai delete networkpolicy --all`, then `deploy.ps1 -Cluster 1` puts them back. |
| `create-clusters.ps1`: port is already allocated | Another program uses 18080, 13000, 19090, 28080 or 29090. Find it: `Get-NetTCPConnection -LocalPort 18080`. Change `hostPort` in `kind/cluster-*.yaml` and create the cluster again. |
| HPA `TARGETS <unknown>` | metrics-server not ready, or the pod has no CPU request. `kubectl -n kube-system logs deploy/metrics-server`. |
| ScaledObject `READY False` | `kubectl -n ecom describe scaledobject <name>`; KEDA cannot reach Kafka or the topic does not exist (`KAFKA_AUTO_CREATE_TOPICS_ENABLE` is false: create topics explicitly). |
| `kubectl apply` says `conflict` with field manager | Something was changed by hand with another tool. `deploy.ps1` takes over the fields (`--force-conflicts`); run it again. |
| Very slow answers, `503 ASSISTANT_BUSY` | Ollama on CPU answers one question at a time on purpose (`OLLAMA_NUM_PARALLEL=1`). More agent-service pods do not help; a GPU or a smaller model does. See [docs/11](../docs/11-model-serving-and-load-tests.md). |

## Delete everything

```powershell
kind delete cluster --name ecom-2
kind delete cluster --name ecom-1      # deletes all data and downloaded models of the cluster
```

To keep a cluster but free its memory, stop its node container (`docker stop ecom-1-control-plane`) and start it
again later (`docker start ecom-1-control-plane`); everything comes back, data included.
