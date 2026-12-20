<#
.SYNOPSIS
    Builds the Docker image of each microservice and loads it into the Kind clusters (no registry needed).

.DESCRIPTION
    Uses docker/spring-service/Dockerfile (the same image recipe as for Docker Compose), tags ecom/<service>:dev, and
    copies each image into every existing Kind cluster with "kind load docker-image". The pods use
    imagePullPolicy IfNotPresent, so after a rebuild they must be restarted to use the new image: -Restart does it.
    The first build downloads Maven dependencies (a few minutes); later builds reuse them.

    Run the tests before building images: mvn verify (the image build skips them).

.EXAMPLE
    .\kubernetes\scripts\build-images.ps1
.EXAMPLE
    .\kubernetes\scripts\build-images.ps1 -Services agent-service,policy-service -Restart
#>
param(
    [ValidateSet('user-service', 'order-service', 'inventory-service', 'policy-service', 'agent-service',
        'notification-service', 'api-gateway')]
    [string[]]$Services = @('user-service', 'order-service', 'inventory-service', 'policy-service', 'agent-service',
        'notification-service', 'api-gateway'),

    [string]$Tag = 'dev',

    # Restart the service's pods in every cluster after loading the new image.
    [switch]$Restart
)

$RepoRoot = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path

$clusters = @(& kind get clusters | Where-Object { $_ -like 'ecom-*' })
if ($LASTEXITCODE -ne 0) { throw 'kind is not installed, or Docker is not running.' }
if ($clusters.Count -eq 0) { Write-Warning 'No ecom-* Kind cluster yet: the images are built but not loaded.' }

foreach ($service in $Services) {
    $image = "ecom/${service}:$Tag"
    Write-Host ''
    Write-Host "==> $image" -ForegroundColor Cyan
    & docker build -f (Join-Path $RepoRoot 'docker\spring-service\Dockerfile') --build-arg "SERVICE=$service" `
        -t $image $RepoRoot
    if ($LASTEXITCODE -ne 0) { throw "docker build failed for $service." }

    foreach ($cluster in $clusters) {
        & kind load docker-image $image --name $cluster
        if ($LASTEXITCODE -ne 0) { throw "kind load failed for $image into $cluster." }
        if ($Restart) {
            # policy-ingestion-worker (phase 6) runs the policy-service image too.
            $deployments = @($service)
            if ($service -eq 'policy-service') { $deployments += 'policy-ingestion-worker' }
            foreach ($deployment in $deployments) {
                $found = & kubectl --context "kind-$cluster" get deployment $deployment -n ecom --ignore-not-found -o name
                if ($found) {
                    & kubectl --context "kind-$cluster" rollout restart "deployment/$deployment" -n ecom
                }
            }
        }
    }
}
