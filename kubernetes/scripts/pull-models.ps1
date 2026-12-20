<#
.SYNOPSIS
    Downloads the Ollama models again, for example after changing MODELS_TO_PULL in
    kubernetes/infrastructure/ollama/configmap.yaml. Models already on the volume are only checked.

.DESCRIPTION
    A Kubernetes Job cannot be changed or restarted, so the job ollama-model-pull is deleted and created again from
    kubernetes/infrastructure/ollama/model-pull-job.yaml. Only the job is applied: applying the whole Ollama folder
    would undo the cluster-1 overlay (the NodePort that cluster 2 uses).

.EXAMPLE
    kubectl --context kind-ecom-1 apply --server-side -k kubernetes/overlays/local-cluster-1/infrastructure
    .\kubernetes\scripts\pull-models.ps1
#>
param(
    # Ollama runs in cluster 1 only.
    [string]$Context = 'kind-ecom-1'
)

$K8s = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path

& kubectl --context $Context delete job ollama-model-pull -n ecom-ai --ignore-not-found
& kubectl --context $Context apply --server-side --field-manager=ecom-deploy -n ecom-ai `
    -f (Join-Path $K8s 'infrastructure\ollama\model-pull-job.yaml')
if ($LASTEXITCODE -ne 0) { throw 'Could not create the job ollama-model-pull.' }

Write-Host 'Waiting for the job to start ...'
& kubectl --context $Context wait --for=condition=Ready pod -l job-name=ollama-model-pull -n ecom-ai --timeout=5m | Out-Null
# Shows the download as it happens; ends when the job's container ends.
& kubectl --context $Context logs -f job/ollama-model-pull -n ecom-ai
& kubectl --context $Context wait --for=condition=complete job/ollama-model-pull -n ecom-ai --timeout=60m
if ($LASTEXITCODE -ne 0) { throw 'The model download did not complete: see the log above.' }
Write-Host 'Models are available.' -ForegroundColor Green
