param(
    [string]$BaseUrl = "http://localhost:8080"
)

$ErrorActionPreference = "Stop"
$scriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$samplesDir = Join-Path $scriptDir "samples"
$runSuffix = [guid]::NewGuid().ToString("N").Substring(0, 8)

function Assert-True {
    param([bool]$Condition, [string]$Message)
    if (-not $Condition) {
        throw "ASSERTION FAILED: $Message"
    }
}

function Invoke-Api {
    param(
        [string]$Method,
        [string]$Uri,
        [hashtable]$Headers = @{},
        [string]$Body = $null
    )
    try {
        if (-not [string]::IsNullOrEmpty($Body)) {
            $resp = Invoke-WebRequest -Uri $Uri -Method $Method -Headers $Headers -ContentType "application/json" -Body $Body -UseBasicParsing -TimeoutSec 10
        } else {
            $resp = Invoke-WebRequest -Uri $Uri -Method $Method -Headers $Headers -UseBasicParsing -TimeoutSec 10
        }
        return [pscustomobject]@{
            StatusCode = [int]$resp.StatusCode
            Body       = ($resp.Content | ConvertFrom-Json)
            RawBody    = $resp.Content
        }
    } catch [System.Net.WebException] {
        $webResp = $_.Exception.Response
        if ($null -eq $webResp) {
            throw
        }
        $statusCode = [int]$webResp.StatusCode
        $reader = New-Object System.IO.StreamReader($webResp.GetResponseStream())
        $raw = $reader.ReadToEnd()
        $reader.Dispose()
        $parsed = $null
        try { $parsed = $raw | ConvertFrom-Json } catch {}
        return [pscustomobject]@{
            StatusCode = $statusCode
            Body       = $parsed
            RawBody    = $raw
        }
    } catch {
        if ($_.Exception.Response) {
            $statusCode = [int]$_.Exception.Response.StatusCode
            $raw = $_.ErrorDetails.Message
            $parsed = $null
            try { $parsed = $raw | ConvertFrom-Json } catch {}
            return [pscustomobject]@{
                StatusCode = $statusCode
                Body       = $parsed
                RawBody    = $raw
            }
        }
        throw
    }
}

try {
    Write-Output "[1/7] Checking application readiness at $BaseUrl/v3/api-docs ..."
    $ready = Invoke-Api -Method "GET" -Uri "$BaseUrl/v3/api-docs"
    Assert-True ($ready.StatusCode -eq 200) "Expected HTTP 200 from /v3/api-docs, got $($ready.StatusCode)"

    Write-Output "[2/7] Submitting clean transcript sample ..."
    $cleanJson = Get-Content (Join-Path $samplesDir "clean-call.json") -Raw
    $cleanKey = "smoke-clean-$runSuffix"
    $cleanRes = Invoke-Api -Method "POST" -Uri "$BaseUrl/api/v1/audits" -Headers @{ "Idempotency-Key" = $cleanKey } -Body $cleanJson
    Assert-True ($cleanRes.StatusCode -eq 201) "Clean audit expected HTTP 201, got $($cleanRes.StatusCode)"
    Assert-True ($cleanRes.Body.status -eq "COMPLETED") "Clean audit expected COMPLETED, got $($cleanRes.Body.status)"
    Assert-True ($cleanRes.Body.decision -eq "PASS") "Clean audit expected PASS, got $($cleanRes.Body.decision)"
    Assert-True ($cleanRes.Body.idempotentReplay -eq $false) "Clean audit expected idempotentReplay=false"

    $cleanGet = Invoke-Api -Method "GET" -Uri "$BaseUrl/api/v1/audits/$($cleanRes.Body.id)"
    Assert-True ($cleanGet.StatusCode -eq 200) "Audit retrieval expected HTTP 200, got $($cleanGet.StatusCode)"

    Write-Output "[3/7] Submitting violating transcript sample (FIN-001 + PRI-001) ..."
    $violJson = Get-Content (Join-Path $samplesDir "violation-financial-pii.json") -Raw
    $violKey = "smoke-viol-$runSuffix"
    $violRes = Invoke-Api -Method "POST" -Uri "$BaseUrl/api/v1/audits" -Headers @{ "Idempotency-Key" = $violKey } -Body $violJson
    Assert-True ($violRes.StatusCode -eq 201) "Violating audit expected HTTP 201, got $($violRes.StatusCode)"
    Assert-True ($violRes.Body.decision -eq "FLAGGED") "Violating audit expected FLAGGED, got $($violRes.Body.decision)"
    Assert-True ($violRes.Body.highestSeverity -eq "CRITICAL") "Violating audit expected CRITICAL severity"
    Assert-True ($violRes.Body.violationCount -ge 2) "Expected at least 2 violations, got $($violRes.Body.violationCount)"
    foreach ($v in $violRes.Body.violations) {
        if ($null -ne $v.matchedExcerpt) {
            Assert-True (-not $v.matchedExcerpt.Contains("123-45-6789")) "Unredacted synthetic SSN leaked in matchedExcerpt"
        }
    }

    Write-Output "[4/7] Replaying violating transcript with same Idempotency-Key ..."
    $replayRes = Invoke-Api -Method "POST" -Uri "$BaseUrl/api/v1/audits" -Headers @{ "Idempotency-Key" = $violKey } -Body $violJson
    Assert-True ($replayRes.StatusCode -eq 200) "Idempotent replay expected HTTP 200, got $($replayRes.StatusCode)"
    Assert-True ($replayRes.Body.idempotentReplay -eq $true) "Replay expected idempotentReplay=true"
    Assert-True ($replayRes.Body.id -eq $violRes.Body.id) "Replay audit ID mismatch"

    Write-Output "[5/7] Testing Idempotency-Key conflict (same key, different payload) ..."
    $conflictJson = Get-Content (Join-Path $samplesDir "conflicting-payload.json") -Raw
    $conflictRes = Invoke-Api -Method "POST" -Uri "$BaseUrl/api/v1/audits" -Headers @{ "Idempotency-Key" = $violKey } -Body $conflictJson
    Assert-True ($conflictRes.StatusCode -eq 409) "Idempotency conflict expected HTTP 409, got $($conflictRes.StatusCode)"
    Assert-True ($conflictRes.Body.errorCode -eq "IDEMPOTENCY_CONFLICT") "Expected IDEMPOTENCY_CONFLICT errorCode"

    Write-Output "[6/7] Submitting adversarial escalation sample (speaker isolation + ESC-001) ..."
    $escJson = Get-Content (Join-Path $samplesDir "adversarial-escalation.json") -Raw
    $escKey = "smoke-esc-$runSuffix"
    $escRes = Invoke-Api -Method "POST" -Uri "$BaseUrl/api/v1/audits" -Headers @{ "Idempotency-Key" = $escKey } -Body $escJson
    Assert-True ($escRes.StatusCode -eq 201) "Escalation audit expected HTTP 201, got $($escRes.StatusCode)"
    Assert-True ($escRes.Body.decision -eq "ESCALATED") "Escalation audit expected ESCALATED, got $($escRes.Body.decision)"
    Assert-True ($escRes.Body.escalationRequired -eq $true) "Expected escalationRequired=true"
    $priCount = @($escRes.Body.violations | Where-Object { $_.policyId -eq "PRI-001" }).Count
    Assert-True ($priCount -eq 0) "Customer-uttered SSN must not trigger PRI-001"

    Write-Output "[7/7] Checking aggregate analytics endpoint ..."
    $analyticsRes = Invoke-Api -Method "GET" -Uri "$BaseUrl/api/v1/analytics/summary"
    Assert-True ($analyticsRes.StatusCode -eq 200) "Analytics expected HTTP 200, got $($analyticsRes.StatusCode)"
    Assert-True ($analyticsRes.Body.totalAudits -ge 3) "Expected at least 3 persisted audits in analytics"
    Assert-True ($analyticsRes.Body.failedAudits -eq 0) "Expected failedAudits=0 during smoke test"

    Write-Output "SMOKE TEST PASSED: clean=PASS, violation=FLAGGED, replay=200, conflict=409, escalation=ESCALATED, analytics=200."
    exit 0
} catch {
    Write-Error "SMOKE TEST FAILED: $($_.Exception.Message)"
    exit 1
}
