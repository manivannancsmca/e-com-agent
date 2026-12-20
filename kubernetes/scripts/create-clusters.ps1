<#
.SYNOPSIS
    Creates the local Kind clusters ecom-1 and/or ecom-2 (kubernetes/kind/cluster-*.yaml).

.DESCRIPTION
    A cluster that already exists is left alone. Each cluster is one Docker container ("node"); its kubectl context is
    kind-ecom-1 or kind-ecom-2. Delete a cluster, with all its data, with:  kind delete cluster --name ecom-1

.EXAMPLE
    .\kubernetes\scripts\create-clusters.ps1                  # cluster 1 only (it hosts Ollama and Qdrant)
.EXAMPLE
    .\kubernetes\scripts\create-clusters.ps1 -Clusters 1,2
#>
param(
    [ValidateSet('1', '2')]
    [string[]]$Clusters = @('1')
)

$K8s = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path

foreach ($tool in 'docker', 'kind', 'kubectl') {
    if (-not (Get-Command $tool -ErrorAction SilentlyContinue)) { throw "$tool is not installed or not on PATH." }
}

# Docker Desktop must run, with enough memory for the Kind nodes (Settings > Resources, or .wslconfig for WSL 2).
$memoryBytes = & docker info --format '{{.MemTotal}}'
if ($LASTEXITCODE -ne 0) { throw 'Docker is not running. Start Docker Desktop and try again.' }
$memoryGb = [math]::Round([double]$memoryBytes / 1GB, 1)
$neededGb = if ($Clusters.Count -gt 1) { 24 } else { 16 }
if ($memoryGb -lt $neededGb) {
    Write-Warning ("Docker has $memoryGb GB of memory; about $neededGb GB is needed for cluster(s) $($Clusters -join ', ') " +
        '(Ollama alone uses 6-8 GB). Pods may stay Pending. See kubernetes/README.md, "Memory".')
}

$existing = & kind get clusters
foreach ($number in $Clusters) {
    $name = "ecom-$number"
    if ($existing -contains $name) {
        Write-Host "Cluster $name exists already: left as it is."
        continue
    }
    Write-Host "Creating cluster $name ..." -ForegroundColor Cyan
    & kind create cluster --config (Join-Path $K8s "kind\cluster-$number.yaml")
    if ($LASTEXITCODE -ne 0) { throw "kind create cluster failed for $name." }
}

Write-Host ''
Write-Host 'Next: build and load the images, then deploy:' -ForegroundColor Green
Write-Host "  .\kubernetes\scripts\build-images.ps1"
foreach ($number in $Clusters) { Write-Host "  .\kubernetes\scripts\deploy.ps1 -Cluster $number" }
