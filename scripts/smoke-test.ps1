<#
.SYNOPSIS
  HealthAI Platform - end-to-end smoke test (Windows PowerShell 5.1+ / 7).
.EXAMPLE
  .\scripts\smoke-test.ps1
  .\scripts\smoke-test.ps1 -FrontendUrl https://dev.healthai.example.com -ApiUrl https://dev.healthai.example.com -AiUrl ''
#>
[CmdletBinding()]
param(
    [string]$FrontendUrl = 'http://localhost:3000',
    [string]$ApiUrl = 'http://localhost:8080',
    [string]$AiUrl = 'http://localhost:8000',
    [string]$Email = 'demo@healthai.com',
    [string]$Password = 'Password@123'
)

$ErrorActionPreference = 'Continue'
$script:Passed = 0
$script:Failed = 0
function Pass($m) { Write-Host "  PASS $m" -ForegroundColor Green; $script:Passed++ }
function Fail($m) { Write-Host "  FAIL $m" -ForegroundColor Red; $script:Failed++ }

function Get-Status([string]$Url, [hashtable]$Headers = @{}) {
    try {
        $r = Invoke-WebRequest -Uri $Url -Headers $Headers -UseBasicParsing -TimeoutSec 15
        return [int]$r.StatusCode
    } catch {
        if ($_.Exception.Response) { return [int]$_.Exception.Response.StatusCode }
        return 0
    }
}

function Test-Get([string]$Name, [string]$Url, [string]$Expect = '') {
    try {
        $r = Invoke-WebRequest -Uri $Url -UseBasicParsing -TimeoutSec 10
        if (-not $Expect -or $r.Content -match [regex]::Escape($Expect)) { Pass "$Name ($Url)" }
        else { Fail "$Name unexpected body: $($r.Content.Substring(0, [Math]::Min(200, $r.Content.Length)))" }
    } catch { Fail "$Name ($Url): $($_.Exception.Message)" }
}

Write-Host '== Health checks'
Test-Get 'frontend' "$FrontendUrl/"
Test-Get 'backend-java health' "$ApiUrl/actuator/health" '"UP"'
if ($AiUrl) { Test-Get 'backend-ai health' "$AiUrl/health" '"ok"' }

Write-Host "== Authentication ($Email)"
$token = $null
try {
    $body = @{ email = $Email; password = $Password } | ConvertTo-Json
    $login = Invoke-RestMethod -Method Post -Uri "$ApiUrl/api/v1/auth/login" -ContentType 'application/json' -Body $body -TimeoutSec 15
    $token = $login.accessToken
    if ($token) { Pass 'login returned accessToken' } else { Fail 'login response had no accessToken' }
} catch { Fail "login failed: $($_.Exception.Message)" }

if ($token) {
    Write-Host '== Authenticated API'
    $h = @{ Authorization = "Bearer $token" }
    foreach ($path in '/api/v1/users/me', '/api/v1/dashboard/summary', '/api/v1/doctors', '/api/v1/medications?active=true') {
        $code = Get-Status "$ApiUrl$path" $h
        if ($code -eq 200) { Pass "GET $path -> 200" } else { Fail "GET $path -> $code" }
    }
    Write-Host '== Frontend nginx /api proxy'
    $code = Get-Status "$FrontendUrl/api/v1/users/me" $h
    if ($code -eq 200) { Pass "proxy /api/v1/users/me -> 200" } else { Fail "proxy /api/v1/users/me -> $code" }
}

Write-Host '== Negative check'
$code = Get-Status "$ApiUrl/api/v1/users/me"
if ($code -eq 401 -or $code -eq 403) { Pass "unauthenticated /users/me -> $code" } else { Fail "unauthenticated /users/me -> $code (expected 401)" }

Write-Host ''
Write-Host "Result: $script:Passed passed, $script:Failed failed"
if ($script:Failed -gt 0) { exit 1 }
