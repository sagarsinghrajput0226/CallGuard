[CmdletBinding()]
param(
    [string]$ContainerName = "callguard-demo",
    [string]$VolumeName = "callguard_demo_data",
    [switch]$RemoveVolume
)

$ErrorActionPreference = "Stop"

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

try {
    if (-not (Get-Command docker -ErrorAction SilentlyContinue)) {
        throw "Docker CLI ('docker') was not found on PATH."
    }

    Invoke-DockerCommand -Arguments @("info", "--format", "Docker Server {{.ServerVersion}}") | Out-Null

    $existingContainers = @(Invoke-DockerCommand -Arguments @("ps", "-a", "--format", "{{.Names}}") -CaptureOutput)
    if ($existingContainers -contains $ContainerName) {
        Write-Host "Stopping and removing demo container '$ContainerName' ..."
        Invoke-DockerCommand -Arguments @("stop", "-t", "10", $ContainerName) | Out-Null
        Invoke-DockerCommand -Arguments @("rm", "-f", $ContainerName) | Out-Null
        Write-Host "Removed container '$ContainerName'."
    } else {
        Write-Host "Demo container '$ContainerName' does not exist; nothing to remove."
    }

    $existingVolumes = @(Invoke-DockerCommand -Arguments @("volume", "ls", "--format", "{{.Name}}") -CaptureOutput)
    if ($RemoveVolume) {
        if ($existingVolumes -contains $VolumeName) {
            Write-Host "Removing persistent volume '$VolumeName' (-RemoveVolume specified) ..."
            Invoke-DockerCommand -Arguments @("volume", "rm", $VolumeName) | Out-Null
            Write-Host "Removed volume '$VolumeName'."
        } else {
            Write-Host "Volume '$VolumeName' does not exist; nothing to remove."
        }
    } else {
        if ($existingVolumes -contains $VolumeName) {
            Write-Host "Preserved persistent volume '$VolumeName' (pass -RemoveVolume to delete stored data)."
        } else {
            Write-Host "Volume '$VolumeName' does not exist."
        }
    }

    exit 0
} catch {
    $ErrorActionPreference = "Continue"
    Write-Error "CLEANUP FAILED: $($_.Exception.Message)"
    exit 1
}
