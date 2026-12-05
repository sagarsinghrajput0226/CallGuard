[CmdletBinding()]
param(
    [string]$ImageName = "callguard:1.0.0",
    [string]$ContainerName = "callguard-demo",
    [string]$VolumeName = "callguard_demo_data",
    [ValidateRange(1, 65535)]
    [int]$Port = 8080,
    [ValidateRange(10, 600)]
    [int]$HealthTimeoutSeconds = 120
)

$ErrorActionPreference = "Stop"

$repoRoot = if ($PSScriptRoot) { $PSScriptRoot } else { (Get-Location).Path }
$dockerfilePath = Join-Path $repoRoot "Dockerfile"
$smokeScriptPath = Join-Path $repoRoot "tests\smoke-test.ps1"
$baseUrl = "http://localhost:$Port"

function Invoke-DockerCommand {
    param(
        [Parameter(Mandatory = $true)]
        [string[]]$Arguments,
        [switch]$CaptureOutput
    )

    $prevPref = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    try {
        if ($CaptureOutput) {
            $output = & docker @Arguments
            $exitCode = $LASTEXITCODE
            if ($exitCode -ne 0) {
                throw "Docker command failed with exit code ${exitCode}: docker $($Arguments -join ' ')"
            }
            return @($output)
        } else {
            & docker @Arguments
            $exitCode = $LASTEXITCODE
            if ($exitCode -ne 0) {
                throw "Docker command failed with exit code ${exitCode}: docker $($Arguments -join ' ')"
            }
        }
    } finally {
        $ErrorActionPreference = $prevPref
    }
}

function Show-DiagnosticLogs {
    param([string]$TargetContainer)

    Write-Warning "Collecting diagnostic state and recent logs for container '$TargetContainer'..."
    $prevPref = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    try {
        $present = @(& docker ps -a --format "{{.Names}}")
        if ($LASTEXITCODE -eq 0 -and ($present -contains $TargetContainer)) {
            $stateSummary = (& docker inspect --format "State={{.State.Status}}, Health={{if .State.Health}}{{.State.Health.Status}}{{else}}none{{end}}, ExitCode={{.State.ExitCode}}, Error={{.State.Error}}" $TargetContainer) -join " "
            Write-Host "Container inspect: $stateSummary"
            Write-Host "--- Recent container logs (last 60 lines) ---"
            & docker logs --tail 60 $TargetContainer
            Write-Host "--- End container logs ---"
        } else {
            Write-Warning "Container '$TargetContainer' was not created or could not be inspected."
        }
    } finally {
        $ErrorActionPreference = $prevPref
    }
}

function Test-HostPortInUse {
    param([int]$TargetPort)

    $ipProps = [System.Net.NetworkInformation.IPGlobalProperties]::GetIPGlobalProperties()
    $listeners = $ipProps.GetActiveTcpListeners() | Where-Object { $_.Port -eq $TargetPort }
    return ($null -ne $listeners -and @($listeners).Count -gt 0)
}

function Assert-PortAvailable {
    param(
        [int]$TargetPort,
        [int]$ReleaseWaitSeconds = 0
    )

    if ($ReleaseWaitSeconds -gt 0) {
        $releaseDeadline = (Get-Date).AddSeconds($ReleaseWaitSeconds)
        while ((Test-HostPortInUse -TargetPort $TargetPort) -and ((Get-Date) -lt $releaseDeadline)) {
            Start-Sleep -Milliseconds 250
        }
    }

    if (Test-HostPortInUse -TargetPort $TargetPort) {
        throw "Port $TargetPort is already in use on this host. Stop the conflicting service or re-run with -Port <alternatePort> (for example: -Port 18080)."
    }

    $publishedContainers = @(Invoke-DockerCommand -Arguments @("ps", "--filter", "publish=$TargetPort", "--format", "{{.Names}}") -CaptureOutput) |
        Where-Object { -not [string]::IsNullOrWhiteSpace($_) }
    if ($publishedContainers.Count -gt 0) {
        throw "Port $TargetPort is already published by Docker container(s): $($publishedContainers -join ', '). Stop them or re-run with -Port <alternatePort>."
    }
}

$totalStopwatch = [System.Diagnostics.Stopwatch]::StartNew()
$containerStarted = $false

try {
    Write-Host "=== CallGuard End-to-End Demo ==="
    Write-Host "Repository : $repoRoot"
    Write-Host "Image      : $ImageName"
    Write-Host "Container  : $ContainerName"
    Write-Host "Volume     : $VolumeName"
    Write-Host "Endpoint   : $baseUrl"

    if (-not (Test-Path $dockerfilePath)) {
        throw "Dockerfile not found at '$dockerfilePath'. Run this script from the CallGuard repository root."
    }
    if (-not (Test-Path $smokeScriptPath)) {
        throw "Smoke test script not found at '$smokeScriptPath'."
    }
    if (-not (Get-Command docker -ErrorAction SilentlyContinue)) {
        throw "Docker CLI ('docker') was not found on PATH. Install and start Docker Desktop, then retry."
    }

    Write-Host "[1/6] Verifying Docker Desktop daemon availability ..."
    Invoke-DockerCommand -Arguments @("info", "--format", "Docker Server {{.ServerVersion}} ({{.OSType}}/{{.Architecture}})") | Out-Null

    Write-Host "[2/6] Building Docker image '$ImageName' ..."
    $buildStopwatch = [System.Diagnostics.Stopwatch]::StartNew()
    Invoke-DockerCommand -Arguments @("build", "-t", $ImageName, $repoRoot)
    $buildStopwatch.Stop()
    $buildSeconds = [math]::Round($buildStopwatch.Elapsed.TotalSeconds, 2)
    Write-Host "Image build completed in ${buildSeconds}s."

    Write-Host "[3/6] Preparing persistent volume and replacing previous demo container (if any) ..."
    $existingContainers = @(Invoke-DockerCommand -Arguments @("ps", "-a", "--format", "{{.Names}}") -CaptureOutput)
    $replacedPreviousContainer = $false
    if ($existingContainers -contains $ContainerName) {
        $replacedPreviousContainer = $true
        Write-Host "Stopping and removing existing demo container '$ContainerName' (preserving volume '$VolumeName') ..."
        Invoke-DockerCommand -Arguments @("stop", "-t", "10", $ContainerName) | Out-Null
        Invoke-DockerCommand -Arguments @("rm", "-f", $ContainerName) | Out-Null
    }

    Assert-PortAvailable -TargetPort $Port -ReleaseWaitSeconds ($(if ($replacedPreviousContainer) { 8 } else { 0 }))

    $existingVolumes = @(Invoke-DockerCommand -Arguments @("volume", "ls", "--format", "{{.Name}}") -CaptureOutput)
    if ($existingVolumes -contains $VolumeName) {
        $volumeStatus = "reused existing persistent volume"
        Write-Host "Reusing existing persistent volume '$VolumeName'."
    } else {
        $volumeStatus = "created new persistent volume"
        Write-Host "Creating persistent volume '$VolumeName' ..."
        Invoke-DockerCommand -Arguments @("volume", "create", $VolumeName) | Out-Null
    }

    Write-Host "[4/6] Starting CallGuard container '$ContainerName' on port $Port ..."
    $startupStopwatch = [System.Diagnostics.Stopwatch]::StartNew()
    Invoke-DockerCommand -Arguments @(
        "run", "-d",
        "--name", $ContainerName,
        "-p", "${Port}:8080",
        "-v", "${VolumeName}:/var/lib/callguard/data",
        $ImageName
    ) | Out-Null
    $containerStarted = $true

    Write-Host "[5/6] Waiting for container health status (timeout: ${HealthTimeoutSeconds}s) ..."
    $deadline = (Get-Date).AddSeconds($HealthTimeoutSeconds)
    $healthy = $false
    $lastStatus = "unknown"

    while ((Get-Date) -lt $deadline) {
        $inspectLine = (Invoke-DockerCommand -Arguments @(
            "inspect",
            "--format", "{{.State.Status}}|{{if .State.Health}}{{.State.Health.Status}}{{else}}none{{end}}|{{.State.ExitCode}}",
            $ContainerName
        ) -CaptureOutput) -join ""

        $parts = $inspectLine.Trim().Split("|")
        $runState = if ($parts.Length -ge 1) { $parts[0] } else { "unknown" }
        $healthState = if ($parts.Length -ge 2) { $parts[1] } else { "unknown" }
        $exitCode = if ($parts.Length -ge 3) { $parts[2] } else { "" }
        $lastStatus = "state=$runState, health=$healthState"

        if ($healthState -eq "healthy") {
            $healthy = $true
            break
        }
        if ($runState -in @("exited", "dead")) {
            throw "Container '$ContainerName' stopped unexpectedly ($lastStatus, exitCode=$exitCode)."
        }
        if ($healthState -eq "unhealthy") {
            throw "Container '$ContainerName' reported unhealthy ($lastStatus)."
        }

        Start-Sleep -Seconds 2
    }

    if (-not $healthy) {
        throw "Timed out after ${HealthTimeoutSeconds}s waiting for container '$ContainerName' to become healthy ($lastStatus)."
    }

    $startupStopwatch.Stop()
    $startupSeconds = [math]::Round($startupStopwatch.Elapsed.TotalSeconds, 2)
    Write-Host "Container is healthy in ${startupSeconds}s."

    Write-Host "[6/6] Running verified PowerShell smoke suite against $baseUrl ..."
    $smokeStopwatch = [System.Diagnostics.Stopwatch]::StartNew()
    $prevPref = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    try {
        & powershell -ExecutionPolicy Bypass -File $smokeScriptPath -BaseUrl $baseUrl
        $smokeExitCode = $LASTEXITCODE
    } finally {
        $ErrorActionPreference = $prevPref
    }
    $smokeStopwatch.Stop()
    $smokeSeconds = [math]::Round($smokeStopwatch.Elapsed.TotalSeconds, 2)

    if ($smokeExitCode -ne 0) {
        throw "Smoke test suite failed with exit code $smokeExitCode."
    }

    $analytics = Invoke-RestMethod -Uri "$baseUrl/api/v1/analytics/summary" -Method Get -TimeoutSec 10
    $totalStopwatch.Stop()
    $totalSeconds = [math]::Round($totalStopwatch.Elapsed.TotalSeconds, 2)

    Write-Host ""
    Write-Host "=== CallGuard Demo Summary ==="
    Write-Host "Status           : SUCCESS"
    Write-Host "Outcomes Verified: PASS, FLAGGED (redacted PII), ESCALATED (speaker isolation)"
    Write-Host "Idempotency      : Replay HTTP 200 (idempotentReplay=true) + Conflict HTTP 409 verified"
    Write-Host ("Analytics Totals : totalAudits={0}, completed={1}, pass={2}, flagged={3}, escalated={4}, failed={5}, totalViolations={6}" -f `
        $analytics.totalAudits, $analytics.completedAudits, $analytics.passCount, $analytics.flaggedCount, $analytics.escalatedCount, $analytics.failedAudits, $analytics.totalViolations)
    Write-Host "Volume State     : $VolumeName ($volumeStatus)"
    Write-Host "Timings          : build=${buildSeconds}s | startup+health=${startupSeconds}s | smoke=${smokeSeconds}s | total=${totalSeconds}s"
    Write-Host "API Docs / UI    : $baseUrl/swagger-ui.html  ($baseUrl/v3/api-docs)"
    Write-Host "Cleanup (keep DB): powershell -ExecutionPolicy Bypass -File .\cleanup-demo.ps1"
    exit 0
} catch {
    $totalStopwatch.Stop()
    $errorMessage = $_.Exception.Message
    if ($containerStarted) {
        Show-DiagnosticLogs -TargetContainer $ContainerName
    }
    $ErrorActionPreference = "Continue"
    Write-Error "DEMO FAILED after $([math]::Round($totalStopwatch.Elapsed.TotalSeconds, 2))s: $errorMessage"
    exit 1
}
