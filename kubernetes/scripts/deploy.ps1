<#
.SYNOPSIS
    Deploys the platform to one local Kind cluster (ecom-1 or ecom-2), in a safe order.

.DESCRIPTION
    1. Cluster add-ons: metrics-server (for the HPA) and KEDA (for Kafka autoscaling).
    2. Namespaces.
    3. Secrets made from the .env file of the repository (never committed), and the database init scripts.
    4. Infrastructure: MySQL, PostgreSQL, Redis, Kafka, monitoring, and in cluster 1 Ollama and Qdrant. Waits until
       each one is ready.
    5. Cluster 1: waits until the job ollama-model-pull has downloaded the models (about 4 GB the first time).
    6. The microservices, and waits until they are ready.

    Run it again at any time: every step only changes what differs. Build and load the images first with
    build-images.ps1. Works with Windows PowerShell 5.1 and PowerShell 7.

.EXAMPLE
    .\kubernetes\scripts\deploy.ps1 -Cluster 1
.EXAMPLE
    .\kubernetes\scripts\deploy.ps1 -Cluster 2      # after cluster 1: cluster 2 uses cluster 1's Ollama and Qdrant
#>
param(
    [Parameter(Mandatory = $true)]
    [ValidateSet('1', '2')]
    [string]$Cluster,

    # Do not wait for the model download (cluster 1). agent-service and policy-service still wait for their model
    # at startup, at most 15 minutes.
    [switch]$SkipModelWait
)

$RepoRoot = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$K8s = Join-Path $RepoRoot 'kubernetes'
$Context = "kind-ecom-$Cluster"
$Utf8NoBom = New-Object System.Text.UTF8Encoding $false

# ---- Helpers -------------------------------------------------------------------------------------------------------

function Write-Step([string]$Text) {
    Write-Host ''
    Write-Host "==> $Text" -ForegroundColor Cyan
}

# Runs kubectl against this cluster only (never the current context), and stops the script when it fails.
function Invoke-Kubectl {
    & kubectl --context $Context @args
    if ($LASTEXITCODE -ne 0) {
        throw "kubectl $($args -join ' ') failed (exit code $LASTEXITCODE)."
    }
}

# Server-side apply: KEDA's CRDs are too large for client-side apply, and the same mode is used everywhere.
function Invoke-Apply([string]$Kustomization) {
    Invoke-Kubectl apply --server-side --force-conflicts --field-manager=ecom-deploy -k $Kustomization
}

# Applies one object written as JSON. The JSON goes through a temporary file, deleted at once: secret values never
# appear on a command line, and Windows PowerShell 5.1 does not re-encode them on a pipe.
function Invoke-ApplyObject([hashtable]$Object) {
    $file = Join-Path ([System.IO.Path]::GetTempPath()) ("ecom-" + [guid]::NewGuid().ToString('N') + '.json')
    try {
        [System.IO.File]::WriteAllText($file, ($Object | ConvertTo-Json -Depth 6), $Utf8NoBom)
        Invoke-Kubectl apply --server-side --force-conflicts --field-manager=ecom-deploy -f $file | Out-Null
    }
    finally {
        Remove-Item -LiteralPath $file -Force -ErrorAction SilentlyContinue
    }
}

# The .env file, read like Spring Boot reads it (KEY=VALUE lines, # comments).
function Read-DotEnv([string]$Path) {
    if (-not (Test-Path -LiteralPath $Path)) {
        throw "$Path not found. Create it once with: Copy-Item .env.example .env   (then replace the placeholder values)"
    }
    $values = @{}
    foreach ($line in [System.IO.File]::ReadAllLines($Path)) {
        $trimmed = $line.Trim()
        if ($trimmed -eq '' -or $trimmed.StartsWith('#')) { continue }
        $equals = $trimmed.IndexOf('=')
        if ($equals -lt 1) { continue }
        $values[$trimmed.Substring(0, $equals).Trim()] = $trimmed.Substring($equals + 1).Trim()
    }
    return $values
}

function Get-EnvValue([string]$Name, [switch]$Optional) {
    if ($DotEnv.ContainsKey($Name) -and $DotEnv[$Name] -ne '') {
        return $DotEnv[$Name]
    }
    if ($Optional) { return $null }
    throw "$Name is missing in .env. Add it: see .env.example, section 'Kubernetes (Kind)'."
}

# One Secret. $Data maps each key of the Secret to the name of a .env variable.
function Set-Secret([string]$Namespace, [string]$Name, [System.Collections.Specialized.OrderedDictionary]$Data,
        [string[]]$OptionalKeys = @()) {
    $encoded = [ordered]@{}
    foreach ($key in $Data.Keys) {
        $value = Get-EnvValue $Data[$key] -Optional:($OptionalKeys -contains $key)
        if ($null -ne $value) {
            $encoded[$key] = [Convert]::ToBase64String([System.Text.Encoding]::UTF8.GetBytes($value))
        }
    }
    Invoke-ApplyObject @{
        apiVersion = 'v1'
        kind       = 'Secret'
        type       = 'Opaque'
        metadata   = @{ name = $Name; namespace = $Namespace; labels = @{ 'app.kubernetes.io/managed-by' = 'deploy.ps1' } }
        data       = $encoded
    }
    Write-Host "  secret $Namespace/$Name ($($encoded.Keys -join ', '))"
}

# One ConfigMap holding every file of a folder (the database init scripts, kept once in docker/).
function Set-ConfigMapFromFolder([string]$Namespace, [string]$Name, [string]$Folder) {
    $data = [ordered]@{}
    foreach ($file in (Get-ChildItem -LiteralPath $Folder -File | Sort-Object Name)) {
        # Linux line endings, whatever the Git checkout did: bash fails on "\r".
        $data[$file.Name] = [System.IO.File]::ReadAllText($file.FullName).Replace("`r`n", "`n")
    }
    Invoke-ApplyObject @{
        apiVersion = 'v1'
        kind       = 'ConfigMap'
        metadata   = @{ name = $Name; namespace = $Namespace; labels = @{ 'app.kubernetes.io/managed-by' = 'deploy.ps1' } }
        data       = $data
    }
    Write-Host "  configmap $Namespace/$Name ($($data.Keys -join ', '))"
}

function Wait-Rollout([string]$Namespace, [string]$Workload, [string]$Timeout = '10m') {
    Write-Host "  waiting for $Namespace/$Workload ..."
    Invoke-Kubectl rollout status $Workload -n $Namespace --timeout=$Timeout | Out-Null
}

function Wait-ModelPull {
    $deadline = (Get-Date).AddMinutes(60)
    while ($true) {
        $succeeded = & kubectl --context $Context get job ollama-model-pull -n ecom-ai -o 'jsonpath={.status.succeeded}'
        if ($succeeded -eq '1') { return }
        $failed = & kubectl --context $Context get job ollama-model-pull -n ecom-ai `
            -o "jsonpath={.status.conditions[?(@.type=='Failed')].status}"
        if ($failed -eq 'True') {
            throw "The model download failed. Look at: kubectl --context $Context logs job/ollama-model-pull -n ecom-ai"
        }
        if ((Get-Date) -gt $deadline) {
            throw 'The model download takes more than 60 minutes. Check the network, then run pull-models.ps1.'
        }
        Start-Sleep -Seconds 15
    }
}

# ---- Checks --------------------------------------------------------------------------------------------------------

foreach ($tool in 'kubectl', 'kind') {
    if (-not (Get-Command $tool -ErrorAction SilentlyContinue)) { throw "$tool is not installed or not on PATH." }
}
$contexts = & kubectl config get-contexts -o name
if ($contexts -notcontains $Context) {
    throw "No cluster $Context. Create it first: .\kubernetes\scripts\create-clusters.ps1 -Clusters $Cluster"
}
$DotEnv = Read-DotEnv (Join-Path $RepoRoot '.env')
if ((Get-EnvValue 'QDRANT_API_KEY') -eq 'replace-with-a-long-random-key') {
    Write-Warning 'QDRANT_API_KEY in .env is still the example value. Replace it with a long random value.'
}

# ---- 1. Cluster add-ons --------------------------------------------------------------------------------------------

Write-Step "1/6 Cluster add-ons on $Context (metrics-server, KEDA)"
Invoke-Apply (Join-Path $K8s 'infrastructure\metrics-server')
Invoke-Apply (Join-Path $K8s 'infrastructure\keda')
Invoke-Kubectl wait --for=condition=Established crd/scaledobjects.keda.sh --timeout=120s | Out-Null
Wait-Rollout 'kube-system' 'deployment/metrics-server' '5m'
Wait-Rollout 'keda' 'deployment/keda-operator' '5m'

# ---- 2. Namespaces -------------------------------------------------------------------------------------------------

Write-Step '2/6 Namespaces'
Invoke-Apply (Join-Path $K8s 'infrastructure\namespaces')

# ---- 3. Secrets and init scripts -----------------------------------------------------------------------------------

Write-Step '3/6 Secrets from .env (one per service, only the values it needs) and database init scripts'
Set-Secret 'ecom-data' 'mysql-secrets' ([ordered]@{
        MYSQL_ROOT_PASSWORD      = 'MYSQL_ROOT_PASSWORD'
        USER_DB_PASSWORD         = 'USER_DB_PASSWORD'
        ORDER_DB_PASSWORD        = 'ORDER_DB_PASSWORD'
        INVENTORY_DB_PASSWORD    = 'INVENTORY_DB_PASSWORD'
        AGENT_DB_PASSWORD        = 'AGENT_DB_PASSWORD'
        NOTIFICATION_DB_PASSWORD = 'NOTIFICATION_DB_PASSWORD'
    })
Set-Secret 'ecom-data' 'postgres-secrets' ([ordered]@{
        POSTGRES_PASSWORD  = 'POSTGRES_ADMIN_PASSWORD'
        POLICY_DB_PASSWORD = 'POLICY_DB_PASSWORD'
    })
Set-Secret 'ecom-data' 'redis-secrets' ([ordered]@{ REDIS_PASSWORD = 'REDIS_PASSWORD' })
Set-Secret 'ecom' 'user-service-secrets' ([ordered]@{
        USER_DB_PASSWORD            = 'USER_DB_PASSWORD'
        ORDER_SERVICE_CLIENT_SECRET = 'ORDER_SERVICE_CLIENT_SECRET'
        AGENT_SERVICE_CLIENT_SECRET = 'AGENT_SERVICE_CLIENT_SECRET'
    })
Set-Secret 'ecom' 'order-service-secrets' ([ordered]@{
        ORDER_DB_PASSWORD           = 'ORDER_DB_PASSWORD'
        ORDER_SERVICE_CLIENT_SECRET = 'ORDER_SERVICE_CLIENT_SECRET'
    })
Set-Secret 'ecom' 'inventory-service-secrets' ([ordered]@{ INVENTORY_DB_PASSWORD = 'INVENTORY_DB_PASSWORD' })
Set-Secret 'ecom' 'policy-service-secrets' ([ordered]@{
        POLICY_DB_PASSWORD = 'POLICY_DB_PASSWORD'
        QDRANT_API_KEY     = 'QDRANT_API_KEY'
    })
Set-Secret 'ecom' 'agent-service-secrets' ([ordered]@{
        AGENT_DB_PASSWORD           = 'AGENT_DB_PASSWORD'
        REDIS_PASSWORD              = 'REDIS_PASSWORD'
        AGENT_SERVICE_CLIENT_SECRET = 'AGENT_SERVICE_CLIENT_SECRET'
        AGENT_OPENAI_API_KEY        = 'AGENT_OPENAI_API_KEY'
    }) -OptionalKeys @('AGENT_OPENAI_API_KEY')
Set-Secret 'ecom' 'notification-service-secrets' ([ordered]@{ NOTIFICATION_DB_PASSWORD = 'NOTIFICATION_DB_PASSWORD' })
Set-Secret 'ecom' 'api-gateway-secrets' ([ordered]@{ REDIS_PASSWORD = 'REDIS_PASSWORD' })
if ($Cluster -eq '1') {
    # The shared AI infrastructure and Grafana run in cluster 1 only.
    Set-Secret 'ecom-ai' 'qdrant-secrets' ([ordered]@{
            QDRANT__SERVICE__API_KEY           = 'QDRANT_API_KEY'
            QDRANT__SERVICE__READ_ONLY_API_KEY = 'QDRANT_READ_ONLY_API_KEY'
        })
    Set-Secret 'monitoring' 'prometheus-qdrant-key' ([ordered]@{ 'qdrant-read-only-api-key' = 'QDRANT_READ_ONLY_API_KEY' })
    Set-Secret 'monitoring' 'grafana-secrets' ([ordered]@{ GRAFANA_ADMIN_PASSWORD = 'GRAFANA_ADMIN_PASSWORD' })
}
Set-ConfigMapFromFolder 'ecom-data' 'mysql-init' (Join-Path $RepoRoot 'docker\mysql\init')
Set-ConfigMapFromFolder 'ecom-data' 'postgres-init' (Join-Path $RepoRoot 'docker\postgres\init')

# ---- 4. Infrastructure ---------------------------------------------------------------------------------------------

Write-Step '4/6 Infrastructure (data stores, monitoring, and in cluster 1 Ollama and Qdrant)'
Invoke-Apply (Join-Path $K8s "overlays\local-cluster-$Cluster\infrastructure")
Wait-Rollout 'ecom-data' 'statefulset/mysql'
Wait-Rollout 'ecom-data' 'statefulset/postgres'
Wait-Rollout 'ecom-data' 'statefulset/redis'
Wait-Rollout 'ecom-data' 'statefulset/kafka'
Wait-Rollout 'monitoring' 'statefulset/prometheus'
Wait-Rollout 'monitoring' 'deployment/kafka-exporter'
if ($Cluster -eq '1') {
    Wait-Rollout 'ecom-ai' 'statefulset/ollama'
    Wait-Rollout 'ecom-ai' 'statefulset/qdrant'
    Wait-Rollout 'monitoring' 'deployment/grafana'
}

# ---- 5. Models -----------------------------------------------------------------------------------------------------

if ($Cluster -eq '1' -and -not $SkipModelWait) {
    Write-Step '5/6 Waiting for the models (job ollama-model-pull; the first time about 4 GB, later a quick check)'
    Write-Host "  follow it with: kubectl --context $Context logs -f job/ollama-model-pull -n ecom-ai"
    Wait-ModelPull
    Write-Host '  models are available'
}
else {
    Write-Step '5/6 Models: not waited for here (cluster 2 uses the models of cluster 1)'
}

# ---- 6. Microservices ----------------------------------------------------------------------------------------------

Write-Step '6/6 Microservices'
Invoke-Apply (Join-Path $K8s "overlays\local-cluster-$Cluster\microservices")
foreach ($service in 'user-service', 'inventory-service', 'order-service', 'policy-service', 'agent-service',
    'notification-service', 'api-gateway') {
    Wait-Rollout 'ecom' "deployment/$service" '15m'
}

$gatewayPort = if ($Cluster -eq '1') { 18080 } else { 28080 }
$prometheusPort = if ($Cluster -eq '1') { 19090 } else { 29090 }
Write-Host ''
Write-Host "Cluster $Context is ready." -ForegroundColor Green
Write-Host "  API gateway   http://localhost:$gatewayPort   (Swagger UI: http://localhost:$gatewayPort/swagger-ui.html)"
Write-Host "  Prometheus    http://localhost:$prometheusPort"
if ($Cluster -eq '1') {
    Write-Host '  Grafana       http://localhost:13000   (user admin, password GRAFANA_ADMIN_PASSWORD from .env)'
}
Write-Host "  Upload the sample policies (Git Bash): bash scripts/ingest-sample-policies.sh http://localhost:$gatewayPort"
