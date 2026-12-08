<#
.SYNOPSIS
  HealthAI Platform - local setup for Windows (PowerShell 5.1+ / 7).
.EXAMPLE
  .\scripts\setup-local.ps1
  .\scripts\setup-local.ps1 -Tools      # also start pgAdmin
  .\scripts\setup-local.ps1 -Bedrock    # use AWS Bedrock instead of the mock AI provider
#>
[CmdletBinding()]
param(
    [switch]$Tools,
    [switch]$Bedrock
)

$ErrorActionPreference = 'Stop'
$Root = Split-Path -Parent $PSScriptRoot
Set-Location $Root

function Write-Info($msg) { Write-Host "[info] $msg" -ForegroundColor Cyan }
function Write-Ok($msg)   { Write-Host "[ ok ] $msg" -ForegroundColor Green }
function Fail($msg)       { Write-Host "[fail] $msg" -ForegroundColor Red; exit 1 }

Write-Info 'Checking prerequisites...'
if (-not (Get-Command docker -ErrorAction SilentlyContinue)) { Fail 'Docker Desktop is not installed (https://docs.docker.com/desktop/install/windows-install/)' }
docker info *> $null
if ($LASTEXITCODE -ne 0) { Fail 'Docker daemon is not running - start Docker Desktop' }
docker compose version *> $null
if ($LASTEXITCODE -ne 0) { Fail "Docker Compose v2 is required ('docker compose')" }
Write-Ok ("Docker " + (docker version --format '{{.Server.Version}}') + ", Compose " + (docker compose version --short))
foreach ($tool in 'git', 'curl.exe') {
    if (Get-Command $tool -ErrorAction SilentlyContinue) { Write-Ok "$tool found" } else { Write-Info "$tool not found (optional)" }
}
foreach ($svc in 'frontend', 'backend-java', 'backend-ai') {
    if (-not (Test-Path (Join-Path $svc 'Dockerfile'))) { Fail "$svc\Dockerfile not found" }
}

if (-not (Test-Path '.env')) {
    if (Test-Path '.env.example') {
        Copy-Item '.env.example' '.env'
        Write-Ok 'Created .env from .env.example'
    } else {
        Write-Info 'No .env.example found - using defaults baked into docker-compose.yml'
    }
} else {
    Write-Info '.env already exists - leaving it untouched'
}

if ($Bedrock -and -not (Test-Path 'docker-compose.override.yml')) {
    Copy-Item 'docker-compose.override.example.yml' 'docker-compose.override.yml'
    Write-Ok 'Enabled Bedrock mode (docker-compose.override.yml)'
}

Write-Info 'Building and starting containers (first build can take several minutes)...'
$composeArgs = @()
if ($Tools) { $composeArgs += @('--profile', 'tools') }
$composeArgs += @('up', '-d', '--build')
docker compose @composeArgs
if ($LASTEXITCODE -ne 0) { Fail 'docker compose up failed' }

Write-Info 'Waiting for backend-java to become healthy...'
$status = 'starting'
for ($i = 0; $i -lt 60; $i++) {
    $status = docker inspect -f '{{.State.Health.Status}}' healthai-backend-java 2>$null
    if ($status -eq 'healthy') { break }
    Start-Sleep -Seconds 5
}
if ($status -eq 'healthy') { Write-Ok 'backend-java is healthy' } else { Write-Info 'backend-java not healthy yet - check: docker compose logs -f backend-java' }

docker compose ps
Write-Host @"

  Frontend     http://localhost:3000
  Java API     http://localhost:8080/swagger-ui.html
  AI service   http://localhost:8000/health
  pgAdmin      http://localhost:5050  (with -Tools)
  Demo login   demo@healthai.com / Password@123

  Smoke test:  .\scripts\smoke-test.ps1
"@
